package com.pulseforge.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.Sample;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Singleton that manages SSE subscribers and in-memory sample replay per run.
 * Isolation rule: a slow or dead client is dropped, never slowing down the publisher.
 */
@Component
public class RunEventBus {
    private static final Logger log = LoggerFactory.getLogger(RunEventBus.class);
    private static final int MAX_VIEWERS = 20;
    private static final int BUFFER_SIZE  = 600;

    private final ObjectMapper mapper;
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> listeners  = new ConcurrentHashMap<>();
    private final Map<String, SampleBuffer>                     buffers    = new ConcurrentHashMap<>();
    private final ScheduledExecutorService keepalive =
        Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());

    public RunEventBus(ObjectMapper mapper) {
        this.mapper = mapper;
        keepalive.scheduleAtFixedRate(this::sendKeepalives, 15, 15, TimeUnit.SECONDS);
    }

    // ── lifecycle ────────────────────────────────────────────────────────────

    public void initRun(String runId) {
        buffers.put(runId, new SampleBuffer(BUFFER_SIZE));
        listeners.put(runId, new CopyOnWriteArrayList<>());
    }

    public boolean hasBuffer(String runId) {
        return buffers.containsKey(runId);
    }

    public void cleanupRun(String runId) {
        // Keep the buffer for late-joining browsers for 10 minutes, then drop it.
        keepalive.schedule(() -> {
            buffers.remove(runId);
            listeners.remove(runId);
        }, 10, TimeUnit.MINUTES);
    }

    // ── subscribe ────────────────────────────────────────────────────────────

    /**
     * Returns an SseEmitter for the given run. Replays samples the client missed,
     * then streams live ones. For a finished run, replays and closes immediately.
     */
    public SseEmitter subscribe(String runId, RunStatus currentStatus, int fromEventId) {
        SseEmitter emitter = new SseEmitter(Long.MAX_VALUE);

        synchronized (this) {
            SampleBuffer buffer  = buffers.get(runId);
            List<SseEmitter> lst = listeners.get(runId);

            // Replay missed samples
            if (buffer != null) {
                for (SampleBuffer.Entry e : buffer.since(fromEventId)) {
                    trySend(emitter, "sample", e.id(), e.sample());
                }
            }

            // Run already finished: send terminal events and close
            if (isTerminal(currentStatus)) {
                trySendStatus(emitter, buffer == null ? 0 : buffer.lastId() + 1, currentStatus, null);
                trySendRaw(emitter, "done", buffer == null ? 1 : buffer.lastId() + 2, Map.of("status", currentStatus.name()));
                emitter.complete();
                return emitter;
            }

            // Add to live list (capped at MAX_VIEWERS)
            if (lst == null || lst.size() >= MAX_VIEWERS) {
                emitter.complete();
                return emitter;
            }
            lst.add(emitter);
        }

        emitter.onCompletion(() -> removeListener(runId, emitter));
        emitter.onError(e -> removeListener(runId, emitter));
        return emitter;
    }

    // ── publish ──────────────────────────────────────────────────────────────

    public int publishSample(String runId, Sample sample) {
        SampleBuffer buffer = buffers.get(runId);
        if (buffer == null) return -1;
        int id = buffer.add(sample);
        broadcast(runId, "sample", id, sample);
        return id;
    }

    public void publishStatus(String runId, RunStatus status, String reason) {
        SampleBuffer buffer = buffers.get(runId);
        int id = buffer != null ? buffer.lastId() + 1 : 0;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status.name());
        if (reason != null) payload.put("reason", reason);
        broadcastRaw(runId, "status", id, payload);
    }

    public void publishStep(String runId, RunStep step) {
        SampleBuffer buffer = buffers.get(runId);
        int id = (buffer != null ? buffer.lastId() + 1 : 0) + 1000 + step.stepIndex();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stepIndex",    step.stepIndex());
        payload.put("users",        step.users());
        payload.put("verdict",      step.verdict().name());
        payload.put("machineReason",step.machineReason());
        payload.put("humanReason",  step.humanReason());
        payload.put("requests",     step.requests());
        payload.put("p95Ms",        step.p95Ms());
        payload.put("errorRate",    step.errorRate());
        broadcastRaw(runId, "step", id, payload);
    }

    public void publishDone(String runId, Run run) {
        SampleBuffer buffer = buffers.get(runId);
        int id = buffer != null ? buffer.lastId() + 2 : 1;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", run.getStatus().name());
        if (run.getFailureReason() != null) payload.put("reason", run.getFailureReason());
        broadcastRaw(runId, "done", id, payload);

        // Complete all emitters
        List<SseEmitter> lst = listeners.get(runId);
        if (lst != null) {
            for (SseEmitter e : lst) {
                try { e.complete(); } catch (Exception ignored) {}
            }
            lst.clear();
        }
        cleanupRun(runId);
    }

    // ── internals ────────────────────────────────────────────────────────────

    private void broadcast(String runId, String event, int id, Object data) {
        List<SseEmitter> lst = listeners.get(runId);
        if (lst == null || lst.isEmpty()) return;
        lst.removeIf(emitter -> !trySend(emitter, event, id, data));
    }

    private void broadcastRaw(String runId, String event, int id, Object data) {
        List<SseEmitter> lst = listeners.get(runId);
        if (lst == null || lst.isEmpty()) return;
        lst.removeIf(emitter -> !trySendRaw(emitter, event, id, data));
    }

    private boolean trySend(SseEmitter emitter, String event, int id, Object data) {
        try {
            emitter.send(SseEmitter.event()
                .id(String.valueOf(id))
                .name(event)
                .data(mapper.writeValueAsString(data)));
            return true;
        } catch (Exception e) {
            return false; // dead client — caller removes it
        }
    }

    private boolean trySendRaw(SseEmitter emitter, String event, int id, Object data) {
        return trySend(emitter, event, id, data);
    }

    private void trySendStatus(SseEmitter emitter, int id, RunStatus status, String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("status", status.name());
        if (reason != null) payload.put("reason", reason);
        trySend(emitter, "status", id, payload);
    }

    private void sendKeepalives() {
        listeners.forEach((runId, lst) ->
            lst.removeIf(emitter -> {
                try {
                    emitter.send(SseEmitter.event().name("keepalive").data(""));
                    return false;
                } catch (Exception e) {
                    return true;
                }
            })
        );
    }

    private void removeListener(String runId, SseEmitter emitter) {
        List<SseEmitter> lst = listeners.get(runId);
        if (lst != null) lst.remove(emitter);
    }

    private static boolean isTerminal(RunStatus status) {
        return status == RunStatus.COMPLETED
            || status == RunStatus.FAILED
            || status == RunStatus.CANCELLED;
    }
}
