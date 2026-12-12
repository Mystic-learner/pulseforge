package com.pulseforge.service;

import com.pulseforge.model.Metrics;
import com.pulseforge.model.Pattern;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.Sample;
import com.pulseforge.model.StepPlan;
import com.pulseforge.repository.RunRepository;
import com.pulseforge.repository.RunSampleRepository;
import com.pulseforge.repository.RunStepRepository;
import com.pulseforge.worker.HeaderMasker;
import com.pulseforge.worker.LoadWorker;
import com.pulseforge.worker.RunEventBus;
import com.pulseforge.worker.RunSampler;
import com.pulseforge.worker.SampleWriter;
import com.pulseforge.worker.StepRunner;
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
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class RunService {
    private static final Logger log = LoggerFactory.getLogger(RunService.class);

    private final RunRepository runs;
    private final RunSampleRepository sampleRepo;
    private final RunStepRepository stepRepo;
    private final LoadWorker worker;
    private final StepRunner stepRunner;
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
        RunSampleRepository sampleRepo,
        RunStepRepository stepRepo,
        LoadWorker worker,
        StepRunner stepRunner,
        ExecutorService workerPool,
        RunEventBus eventBus,
        @Value("${pulseforge.max-users:500}") int maxUsers,
        @Value("${pulseforge.max-duration-seconds:600}") int maxDurationSeconds,
        @Value("${pulseforge.allow-any-host:false}") boolean allowAnyHost,
        @Value("${demo.service.url:http://localhost:8081}") String demoServiceUrl
    ) {
        this.runs = runs;
        this.sampleRepo = sampleRepo;
        this.stepRepo = stepRepo;
        this.worker = worker;
        this.stepRunner = stepRunner;
        this.workerPool = workerPool;
        this.eventBus = eventBus;
        this.maxUsers = maxUsers;
        this.maxDurationSeconds = maxDurationSeconds;
        this.allowAnyHost = allowAnyHost;
        this.demoServiceUrl = demoServiceUrl;
    }

    // ── CRUD ─────────────────────────────────────────────────────────────────

    public List<Run> getAllRuns(int limit, int offset) {
        return runs.findAllPaged(limit, offset).stream().map(this::maskHeaders).toList();
    }

    public Run createRun(RunRequest request) {
        validate(request);
        Run run = new Run("run-" + UUID.randomUUID(), request, RunStatus.QUEUED, new Metrics(), Instant.now());
        runs.insert(run);
        return maskHeaders(run);
    }

    public void startRun(String id) {
        Run run = runs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() == RunStatus.RUNNING)   return;
        if (run.getStatus() == RunStatus.COMPLETED) throw new ResponseStatusException(HttpStatus.CONFLICT, "Run already completed");
        if (run.getStatus() == RunStatus.FAILED)    throw new ResponseStatusException(HttpStatus.CONFLICT, "Run has already failed");
        if (run.getStatus() == RunStatus.CANCELLED) throw new ResponseStatusException(HttpStatus.CONFLICT, "Run was cancelled");
        validate(run.getRequest());
        URI resolved = TargetRewriter.resolve(run.getRequest().getUrl(), demoServiceUrl, allowAnyHost);
        run.setResolvedUrl(resolved.toString());
        run.setStatus(RunStatus.RUNNING);
        run.setStartedAt(Instant.now());
        runs.update(run);
        if (run.getRequest().getStepPlan() != null) {
            workerPool.submit(() -> executeStepRun(run));
        } else {
            workerPool.submit(() -> execute(run));
        }
    }

    public void stopRun(String id) {
        Run run = runs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() != RunStatus.RUNNING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Run is not currently running");
        AtomicBoolean flag = cancelFlags.get(id);
        if (flag != null) flag.set(true);
    }

    public void deleteRun(String id) {
        Run run = runs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() == RunStatus.RUNNING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot delete a running test");
        runs.deleteById(id); // cascade deletes run_samples via FK
    }

    public Run getRun(String id) {
        return runs.findById(id).map(this::maskHeaders).orElse(null);
    }

    // ── samples ───────────────────────────────────────────────────────────────

    public Map<String, Object> getSamples(String id) {
        Run run = runs.findById(id).orElse(null);
        if (run == null) return null;
        List<RunSample> samples = sampleRepo.findByRunId(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("samples", samples.stream().map(this::toSampleMap).toList());
        result.put("complete", run.isSamplesComplete());
        return result;
    }

    public String getSamplesCsv(String id) {
        List<RunSample> samples = sampleRepo.findByRunId(id);
        StringBuilder sb = new StringBuilder();
        sb.append("elapsed_sec,sampled_at,active_users,requests,errors,errors_4xx,errors_5xx,errors_network,avg_ms,p50_ms,p95_ms,p99_ms,max_ms\n");
        for (RunSample s : samples) {
            sb.append(s.elapsedSec()).append(',')
              .append(s.sampledAt()).append(',')
              .append(s.activeUsers()).append(',')
              .append(s.requests()).append(',')
              .append(s.errors()).append(',')
              .append(s.errors4xx()).append(',')
              .append(s.errors5xx()).append(',')
              .append(s.errorsNetwork()).append(',')
              .append(csv(s.avgMs())).append(',')
              .append(csv(s.p50Ms())).append(',')
              .append(csv(s.p95Ms())).append(',')
              .append(csv(s.p99Ms())).append(',')
              .append(csv(s.maxMs())).append('\n');
        }
        return sb.toString();
    }

    // ── steps ─────────────────────────────────────────────────────────────────

    public Map<String, Object> getSteps(String id) {
        Run run = runs.findById(id).orElse(null);
        if (run == null) return null;
        List<RunStep> steps = stepRepo.findByRunId(id);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("plan",  run.getRequest().getStepPlan()); // null for plain load runs
        result.put("steps", steps.stream().map(this::toStepMap).toList());
        return result;
    }

    public Map<String, Object> toStepMap(RunStep s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("stepIndex",    s.stepIndex());
        m.put("users",        s.users());
        m.put("verdict",      s.verdict().name());
        m.put("machineReason",s.machineReason());
        m.put("humanReason",  s.humanReason());
        m.put("requests",     s.requests());
        m.put("p95Ms",        s.p95Ms());
        m.put("errorRate",    s.errorRate());
        m.put("measuredAt",   s.measuredAt());
        return m;
    }

    // ── analysis ──────────────────────────────────────────────────────────────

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
        if (metrics.getErrorRate() != null && metrics.getErrorRate() >= 0.05)
            diagnosis = "Observed error rate is elevated; inspect failing responses before scaling traffic.";
        else if (metrics.getP95Ms() != null && metrics.getP95Ms() >= 300)
            diagnosis = "Observed p95 latency is high relative to a typical interactive API budget.";
        else
            diagnosis = "Observed traffic completed with stable error rate and latency for this run.";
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
        SampleWriter writer = new SampleWriter(sampleRepo, run.getId());

        int[] tick = {0};
        ScheduledFuture<?> ticker = samplerPool.scheduleAtFixedRate(() -> {
            try {
                Sample s = sampler.tick();
                if (s != null) {
                    eventBus.publishSample(run.getId(), s);
                    writer.accept(toRunSample(run.getId(), s));
                }
                tick[0]++;
                if (tick[0] % 5 == 0) {
                    // metrics-only update: never overwrites status, so a finishing run can't flip back
                    runs.updateMetrics(run.getId(), sampler.getCumulativeMetrics());
                }
            } catch (Exception ex) {
                log.warn("Sampler tick error for run {}: {}", run.getId(), ex.getMessage());
            }
        }, 1, 1, TimeUnit.SECONDS);

        try {
            worker.execute(run, sampler::accept, cancelFlag);

            ticker.cancel(false);
            Sample last = sampler.flush();
            if (last != null) {
                eventBus.publishSample(run.getId(), last);
                writer.accept(toRunSample(run.getId(), last));
            }
            // Final flush rule: COMPLETED only after samples are written
            writer.flush();

            RunStatus finalStatus = cancelFlag.get() ? RunStatus.CANCELLED : RunStatus.COMPLETED;
            run.setStatus(finalStatus);
            run.setFinishedAt(Instant.now());
            if (cancelFlag.get()) run.setFailureReason("Cancelled by user");
            run.setSamplesComplete(!writer.hadFailure());
            run.setMetrics(sampler.getCumulativeMetrics());
            runs.update(run);

            eventBus.publishStatus(run.getId(), finalStatus, run.getFailureReason());
            eventBus.publishDone(run.getId(), run);

        } catch (Exception ex) {
            ticker.cancel(false);
            writer.flush(); // best-effort: save whatever we have
            log.warn("Run {} failed: {}", run.getId(), ex.getMessage());
            run.setStatus(RunStatus.FAILED);
            run.setFinishedAt(Instant.now());
            run.setFailureReason(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            run.setSamplesComplete(!writer.hadFailure());
            run.setMetrics(sampler.getCumulativeMetrics());
            runs.update(run);

            eventBus.publishStatus(run.getId(), RunStatus.FAILED, run.getFailureReason());
            eventBus.publishDone(run.getId(), run);
        } finally {
            cancelFlags.remove(run.getId());
        }
    }

    private void executeStepRun(Run run) {
        StepPlan plan = run.getRequest().getStepPlan();
        AtomicBoolean cancelFlag = new AtomicBoolean(false);
        cancelFlags.put(run.getId(), cancelFlag);

        eventBus.initRun(run.getId());
        AtomicInteger currentVus = new AtomicInteger(plan.startUsers());
        RunSampler sampler = new RunSampler(currentVus::get);
        SampleWriter writer = new SampleWriter(sampleRepo, run.getId());

        int[] tick = {0};
        ScheduledFuture<?> ticker = samplerPool.scheduleAtFixedRate(() -> {
            try {
                Sample s = sampler.tick();
                if (s != null) {
                    eventBus.publishSample(run.getId(), s);
                    writer.accept(toRunSample(run.getId(), s));
                }
                tick[0]++;
                if (tick[0] % 5 == 0) {
                    runs.updateMetrics(run.getId(), sampler.getCumulativeMetrics());
                }
            } catch (Exception ex) {
                log.warn("Sampler tick error for step run {}: {}", run.getId(), ex.getMessage());
            }
        }, 1, 1, TimeUnit.SECONDS);

        try {
            stepRunner.runAllSteps(run, plan, sampler, currentVus, cancelFlag);

            ticker.cancel(false);
            Sample last = sampler.flush();
            if (last != null) {
                eventBus.publishSample(run.getId(), last);
                writer.accept(toRunSample(run.getId(), last));
            }
            writer.flush();

            RunStatus finalStatus = cancelFlag.get() ? RunStatus.CANCELLED : RunStatus.COMPLETED;
            run.setStatus(finalStatus);
            run.setFinishedAt(Instant.now());
            if (cancelFlag.get()) run.setFailureReason("Cancelled by user");
            run.setSamplesComplete(!writer.hadFailure());
            run.setMetrics(sampler.getCumulativeMetrics());
            runs.update(run);

            eventBus.publishStatus(run.getId(), finalStatus, run.getFailureReason());
            eventBus.publishDone(run.getId(), run);

        } catch (Exception ex) {
            ticker.cancel(false);
            writer.flush();
            log.warn("Step run {} failed: {}", run.getId(), ex.getMessage());
            run.setStatus(RunStatus.FAILED);
            run.setFinishedAt(Instant.now());
            run.setFailureReason(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
            run.setSamplesComplete(!writer.hadFailure());
            run.setMetrics(sampler.getCumulativeMetrics());
            runs.update(run);

            eventBus.publishStatus(run.getId(), RunStatus.FAILED, run.getFailureReason());
            eventBus.publishDone(run.getId(), run);
        } finally {
            cancelFlags.remove(run.getId());
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private RunSample toRunSample(String runId, Sample s) {
        return new RunSample(
            runId, s.second(), Instant.now(),
            s.activeUsers(), s.requests(), s.errors(),
            s.errors4xx(), s.errors5xx(), s.errorsNetwork(),
            s.avg(), s.p50(), s.p95(), s.p99(), s.max()
        );
    }

    public Map<String, Object> toSampleMap(RunSample s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("second",        s.elapsedSec());
        m.put("activeUsers",   s.activeUsers());
        m.put("requests",      s.requests());
        m.put("errors",        s.errors());
        m.put("errors4xx",     s.errors4xx());
        m.put("errors5xx",     s.errors5xx());
        m.put("errorsNetwork", s.errorsNetwork());
        m.put("throughput",    (double) s.requests());
        m.put("p50",           s.p50Ms());
        m.put("p95",           s.p95Ms());
        m.put("p99",           s.p99Ms());
        m.put("avg",           s.avgMs());
        m.put("max",           s.maxMs());
        return m;
    }

    void validate(RunRequest request) {
        if (request.getStepPlan() != null) {
            validateStepRequest(request);
            return;
        }
        // resolve() covers requireHttp AND the Docker-loopback check; throws IllegalArgumentException → 400
        TargetRewriter.resolve(request.getUrl(), demoServiceUrl, allowAnyHost);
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
        if (request.getName() == null || request.getName().isBlank()) request.setName(method + " " + request.getUrl());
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

    private void validateStepRequest(RunRequest request) {
        TargetRewriter.resolve(request.getUrl(), demoServiceUrl, allowAnyHost);
        String method = request.getMethod() == null ? "GET" : request.getMethod().trim().toUpperCase();
        if (!List.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD").contains(method))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported HTTP method: " + method);
        request.setMethod(method);
        if (request.getName() == null || request.getName().isBlank())
            request.setName(method + " " + request.getUrl());
        if (request.getHeaders() != null) {
            for (String name : request.getHeaders().keySet()) {
                if (HeaderMasker.isForbidden(name))
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Header '" + name + "' is not allowed");
            }
        }
        StepPlan plan = request.getStepPlan();
        StepPlan.validate(plan, maxDurationSeconds);
        // Backfill display fields from the step plan
        request.setUsers(plan.maxUsers());
        request.setDurationSeconds(plan.stepCount() * plan.stepDurationSec());
        request.setThinkTimeMs(plan.thinkTimeMs());
        request.setPattern("BASELINE");
    }

    private Run maskHeaders(Run run) {
        if (run == null) return null;
        RunRequest req = run.getRequest();
        if (req != null && req.getHeaders() != null) req.setHeaders(HeaderMasker.mask(req.getHeaders()));
        return run;
    }

    private static String round(Double value) {
        if (value == null) return "n/a";
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String csv(Double value) {
        if (value == null) return "";
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
