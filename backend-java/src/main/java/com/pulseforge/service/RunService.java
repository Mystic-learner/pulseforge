package com.pulseforge.service;

import com.pulseforge.model.Metrics;
import com.pulseforge.model.Pattern;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.Sample;
import com.pulseforge.repository.RunRepository;
import com.pulseforge.worker.HeaderMasker;
import com.pulseforge.worker.LoadWorker;
import com.pulseforge.worker.RunEventBus;
import com.pulseforge.worker.RunSampler;
import com.pulseforge.worker.TargetRewriter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class RunService {
    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final RunRepository runs;
    private final LoadWorker worker;
    private final ExecutorService workerPool;
    private final RunEventBus eventBus;
    private final int maxUsers;
    private final int maxDurationSeconds;
    private final boolean allowAnyHost;
    private final String demoServiceUrl;

    private final ScheduledExecutorService samplerPool =
        Executors.newScheduledThreadPool(4, Thread.ofVirtual().factory());
    private final Map<String, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();

    public RunService(
        RunRepository runs,
        LoadWorker worker,
        ExecutorService workerPool,
        RunEventBus eventBus,
        @Value("${pulseforge.max-users:500}") int maxUsers,
        @Value("${pulseforge.max-duration-seconds:600}") int maxDurationSeconds,
        @Value("${pulseforge.allow-any-host:false}") boolean allowAnyHost,
        @Value("${demo.service.url:http://localhost:8081}") String demoServiceUrl
    ) {
        this.runs = runs;
        this.worker = worker;
        this.workerPool = workerPool;
        this.eventBus = eventBus;
        this.maxUsers = maxUsers;
        this.maxDurationSeconds = maxDurationSeconds;
        this.allowAnyHost = allowAnyHost;
        this.demoServiceUrl = demoServiceUrl;
    }

    public List<Run> getAllRuns() {
        return runs.findAllNewestFirst().stream().map(this::maskHeaders).toList();
    }

    public Run createRun(RunRequest request) {
        validate(request);
        Run run = new Run(
            "run-" + UUID.randomUUID(),
            request,
            RunStatus.QUEUED,
            new Metrics(),
            Instant.now()
        );
        runs.insert(run);
        return maskHeaders(run);
    }

    public void startRun(String id) {
        Run run = runs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() == RunStatus.RUNNING) return;
        if (run.getStatus() == RunStatus.COMPLETED) throw new ResponseStatusException(HttpStatus.CONFLICT, "Run already completed");
        if (run.getStatus() == RunStatus.FAILED)    throw new ResponseStatusException(HttpStatus.CONFLICT, "Run has already failed");
        if (run.getStatus() == RunStatus.CANCELLED) throw new ResponseStatusException(HttpStatus.CONFLICT, "Run was cancelled");
        validate(run.getRequest());
        URI resolved = TargetRewriter.resolve(run.getRequest().getUrl(), demoServiceUrl, allowAnyHost);
        run.setResolvedUrl(resolved.toString());
        run.setStatus(RunStatus.RUNNING);
        run.setStartedAt(Instant.now());
        runs.update(run);
        workerPool.submit(() -> execute(run));
    }

    public void stopRun(String id) {
        Run run = runs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() != RunStatus.RUNNING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Run is not currently running");
        }
        AtomicBoolean flag = cancelFlags.get(id);
        if (flag != null) flag.set(true);
    }

    public Run getRun(String id) {
        return runs.findById(id).map(this::maskHeaders).orElse(null);
    }

    public Map<String, Object> getAnalysis(String id) {
        Run run = runs.findById(id).orElse(null);
        if (run == null) return null;
        Metrics metrics = run.getMetrics() == null ? new Metrics() : run.getMetrics();
        Map<String, Object> analysis = new LinkedHashMap<>();
        if (metrics.getRequestCount() <= 0) {
            analysis.put("diagnosis", "No data available");
            analysis.put("evidence", List.of());
            return analysis;
        }
        List<String> evidence = new ArrayList<>();
        evidence.add("p95 latency was " + round(metrics.getP95Ms()) + " ms from " + metrics.getRequestCount() + " observed responses");
        evidence.add("error rate was " + round(metrics.getErrorRate() * 100) + "% (" + metrics.getErrorCount() + " errors / " + metrics.getRequestCount() + " requests)");
        evidence.add("throughput was " + round(metrics.getThroughput()) + " req/s over the collected window");
        String diagnosis;
        if (metrics.getErrorRate() != null && metrics.getErrorRate() >= 0.05) {
            diagnosis = "Observed error rate is elevated; inspect failing responses before scaling traffic.";
        } else if (metrics.getP95Ms() != null && metrics.getP95Ms() >= 300) {
            diagnosis = "Observed p95 latency is high relative to a typical interactive API budget.";
        } else {
            diagnosis = "Observed traffic completed with stable error rate and latency for this run.";
        }
        analysis.put("diagnosis", diagnosis);
        analysis.put("evidence", evidence);
        return analysis;
    }

    // ── async execution ───────────────────────────────────────────────────────

    private void execute(Run run) {
        Pattern pattern  = Pattern.fromValue(run.getRequest().getPattern());
        int users        = run.getRequest().getUsers();
        int duration     = run.getRequest().getDurationSeconds();
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        cancelFlags.put(run.getId(), cancelFlag);

        eventBus.initRun(run.getId());
        RunSampler sampler = new RunSampler(pattern, users, duration);

        // Tick every second, publish sample, flush to DB every 5 ticks
        int[] tick = {0};
        ScheduledFuture<?> ticker = samplerPool.scheduleAtFixedRate(() -> {
            try {
                Sample s = sampler.tick();
                if (s != null) {
                    eventBus.publishSample(run.getId(), s);
                }
                tick[0]++;
                if (tick[0] % 5 == 0) {
                    run.setMetrics(sampler.getCumulativeMetrics());
                    runs.update(run);
                }
            } catch (Exception ex) {
                log.warn("Sampler tick error for run {}: {}", run.getId(), ex.getMessage());
            }
        }, 1, 1, TimeUnit.SECONDS);

        try {
            worker.execute(run, sampler::accept, cancelFlag);

            // Stop ticker and flush remaining observations
            ticker.cancel(false);
            samplerPool.schedule(() -> {}, 0, TimeUnit.MILLISECONDS); // flush
            Sample last = sampler.flush();
            if (last != null) eventBus.publishSample(run.getId(), last);

            RunStatus finalStatus = cancelFlag.get() ? RunStatus.CANCELLED : RunStatus.COMPLETED;
            String failureReason  = cancelFlag.get() ? "Cancelled by user" : null;
            run.setStatus(finalStatus);
            run.setFinishedAt(Instant.now());
            if (failureReason != null) run.setFailureReason(failureReason);
            run.setMetrics(sampler.getCumulativeMetrics());
            runs.update(run);

            eventBus.publishStatus(run.getId(), finalStatus, failureReason);
            eventBus.publishDone(run.getId(), run);

        } catch (Exception ex) {
            ticker.cancel(false);
            log.warn("Run {} failed: {}", run.getId(), ex.getMessage());
            run.setStatus(RunStatus.FAILED);
            run.setFinishedAt(Instant.now());
            run.setFailureReason(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            run.setMetrics(sampler.getCumulativeMetrics());
            runs.update(run);

            eventBus.publishStatus(run.getId(), RunStatus.FAILED, run.getFailureReason());
            eventBus.publishDone(run.getId(), run);
        } finally {
            cancelFlags.remove(run.getId());
        }
    }

    // ── validation ───────────────────────────────────────────────────────────

    void validate(RunRequest request) {
        TargetRewriter.requireHttp(request.getUrl(), allowAnyHost);
        if (request.getUsers() < 1 || request.getUsers() > maxUsers)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Users must be between 1 and " + maxUsers);
        if (request.getDurationSeconds() < 1 || request.getDurationSeconds() > maxDurationSeconds)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duration must be between 1 and " + maxDurationSeconds + " seconds");
        if (request.getThinkTimeMs() < 0 || request.getThinkTimeMs() > 5000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Think time must be between 0 and 5000 ms");
        String method = request.getMethod() == null ? "GET" : request.getMethod().trim().toUpperCase();
        if (!List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD").contains(method))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported HTTP method: " + method);
        request.setMethod(method);
        if (request.getName() == null || request.getName().isBlank())
            request.setName(method + " " + request.getUrl());
        Pattern pattern = Pattern.fromValue(request.getPattern());
        request.setPattern(pattern.name());
        if ((pattern == Pattern.RAMP_UP || pattern == Pattern.SPIKE) && request.getUsers() < 2)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, pattern.name() + " requires at least 2 users");
        if (request.getHeaders() != null) {
            for (String name : request.getHeaders().keySet()) {
                if (HeaderMasker.isForbidden(name))
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Header '" + name + "' is not allowed");
            }
        }
    }

    private Run maskHeaders(Run run) {
        if (run == null) return null;
        RunRequest req = run.getRequest();
        if (req != null && req.getHeaders() != null) req.setHeaders(HeaderMasker.mask(req.getHeaders()));
        return run;
    }

    private static String round(Double value) {
        if (value == null) return "n/a";
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }
}
