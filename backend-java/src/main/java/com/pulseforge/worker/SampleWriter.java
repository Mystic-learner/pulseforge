package com.pulseforge.worker;

import com.pulseforge.model.RunSample;
import com.pulseforge.repository.RunSampleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Async per-run batch writer. Worker virtual threads call accept() lock-free.
 * A dedicated virtual thread drains and batch-inserts every 2 seconds.
 * Never slows the test: if the queue is full, the sample is dropped and
 * hadFailure() becomes true so samplesComplete stays false.
 */
public class SampleWriter {
    private static final Logger log = LoggerFactory.getLogger(SampleWriter.class);
    private static final int QUEUE_CAPACITY = 1200; // 2× max samples; ample headroom

    private final RunSampleRepository repo;
    private final String runId;
    private final LinkedBlockingQueue<RunSample> queue = new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicBoolean failure = new AtomicBoolean(false);
    private volatile boolean running = true;
    private final Thread thread;

    public SampleWriter(RunSampleRepository repo, String runId) {
        this.repo  = repo;
        this.runId = runId;
        this.thread = Thread.ofVirtual().name("sample-writer-" + runId).start(this::loop);
    }

    /** Called from the sampler ticker — non-blocking. */
    public void accept(RunSample sample) {
        if (!queue.offer(sample)) {
            log.warn("SampleWriter queue full for run {}; sample dropped", runId);
            failure.set(true);
        }
    }

    /**
     * Stops the background loop, waits for it to drain, then does a final drain.
     * Must be called before marking a run COMPLETED so samples are flushed first.
     */
    public void flush() {
        running = false;
        thread.interrupt();
        try { thread.join(6_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        drainAndWrite(); // catch any that arrived after the loop exited
    }

    public boolean hadFailure() {
        return failure.get();
    }

    private void loop() {
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            drainAndWrite();
        }
    }

    private void drainAndWrite() {
        List<RunSample> batch = new ArrayList<>();
        queue.drainTo(batch);
        if (batch.isEmpty()) return;
        try {
            repo.insertBatch(batch);
        } catch (Exception ex) {
            log.error("SampleWriter batch insert failed for run {}: {}", runId, ex.getMessage());
            failure.set(true);
        }
    }
}
