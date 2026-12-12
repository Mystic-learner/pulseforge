package com.pulseforge.worker;

import com.pulseforge.model.Observation;
import com.pulseforge.model.Pattern;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.cert.X509Certificate;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

@Component
public class LoadWorker {
    private static final Logger log = LoggerFactory.getLogger(LoadWorker.class);

    private final HttpClient httpClient;
    private final HttpClient tlsSkipClient;
    private final String demoServiceUrl;
    private final Duration requestTimeout;
    private final boolean allowAnyHost;

    @Autowired
    public LoadWorker(
        HttpClient httpClient,
        @Value("${demo.service.url}") String demoServiceUrl,
        @Value("${pulseforge.request-timeout-seconds:10}") int requestTimeoutSeconds,
        @Value("${pulseforge.allow-any-host:false}") boolean allowAnyHost
    ) {
        this.httpClient = httpClient;
        this.tlsSkipClient = buildTlsSkipClient(Duration.ofSeconds(requestTimeoutSeconds));
        this.demoServiceUrl = demoServiceUrl;
        this.requestTimeout = Duration.ofSeconds(requestTimeoutSeconds);
        this.allowAnyHost = allowAnyHost;
    }

    // Test-only convenience constructor — allows any host, skips Spring injection.
    public LoadWorker(HttpClient httpClient, String demoServiceUrl, int requestTimeoutSeconds) {
        this(httpClient, demoServiceUrl, requestTimeoutSeconds, true);
    }

    /**
     * Executes the load test. Each completed observation is delivered to onObservation
     * immediately — no accumulation in memory. The caller is responsible for aggregation.
     * cancelFlag: set to true externally to stop the run early (CANCELLED).
     */
    public void execute(Run run, Consumer<Observation> onObservation, AtomicBoolean cancelFlag) {
        RunRequest request = run.getRequest();
        URI target = TargetRewriter.resolve(request.getUrl(), demoServiceUrl, allowAnyHost);
        int users = Math.max(1, request.getUsers());
        int durationSeconds = Math.max(1, request.getDurationSeconds());
        Pattern pattern = Pattern.fromValue(request.getPattern());
        Instant runStart = Instant.now();
        long runStartMs = runStart.toEpochMilli();
        Instant deadline = runStart.plusSeconds(durationSeconds);

        log.info("Executing run {} against {} with {} VUs for {}s ({})", run.getId(), target, users, durationSeconds, pattern);

        try (ExecutorService vus = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(users);
            for (int i = 0; i < users; i++) {
                PatternScheduler.VuSchedule sched = PatternScheduler.schedule(pattern, i, users, durationSeconds);
                futures.add(vus.submit(() ->
                    driveVu(target, request, runStart, runStartMs, sched.startMs(), sched.stopMs(), onObservation, cancelFlag)
                ));
            }
            while (Instant.now().isBefore(deadline) && !cancelFlag.get()) {
                sleepQuietly(100);
            }
            for (Future<?> future : futures) {
                try {
                    future.get(requestTimeout.toMillis() + 2_000, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                    future.cancel(true);
                }
            }
            vus.shutdownNow();
        }
        log.info("Run {} worker finished", run.getId());
    }

    /**
     * Runs exactly {@code users} VUs against the run's target for {@code durationSec} seconds
     * using a flat (BASELINE) load pattern. Used by {@link com.pulseforge.worker.StepRunner}
     * to drive each warmup and measurement window independently.
     */
    public void executeFixed(Run run, int users, int durationSec,
                             Consumer<Observation> onObservation, AtomicBoolean cancelFlag) {
        URI target = TargetRewriter.resolve(run.getRequest().getUrl(), demoServiceUrl, allowAnyHost);
        Instant runStart = Instant.now();
        long runStartMs = runStart.toEpochMilli();
        Instant deadline = runStart.plusSeconds(durationSec);
        long stopMs = (long) durationSec * 1000;

        try (ExecutorService vus = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(users);
            for (int i = 0; i < users; i++) {
                futures.add(vus.submit(() ->
                    driveVu(target, run.getRequest(), runStart, runStartMs, 0, stopMs, onObservation, cancelFlag)
                ));
            }
            while (Instant.now().isBefore(deadline) && !cancelFlag.get()) {
                sleepQuietly(100);
            }
            for (Future<?> future : futures) {
                try {
                    future.get(requestTimeout.toMillis() + 2_000, TimeUnit.MILLISECONDS);
                } catch (Exception ignored) {
                    future.cancel(true);
                }
            }
            vus.shutdownNow();
        }
    }

    private void driveVu(
        URI target,
        RunRequest request,
        Instant runStart,
        long runStartMs,
        long startMs,
        long stopMs,
        Consumer<Observation> onObservation,
        AtomicBoolean cancelFlag
    ) {
        long waitMs = startMs - Duration.between(runStart, Instant.now()).toMillis();
        if (waitMs > 0) sleepQuietly(waitMs);

        Instant deadline = runStart.plusMillis(stopMs);
        while (Instant.now().isBefore(deadline)
               && !Thread.currentThread().isInterrupted()
               && !cancelFlag.get()) {
            onObservation.accept(send(target, request, runStartMs));
            if (request.getThinkTimeMs() > 0) {
                sleepQuietly(request.getThinkTimeMs());
            }
        }
    }

    Observation send(URI target, RunRequest request, long runStartMs) {
        String method = request.getMethod() == null ? "GET" : request.getMethod().trim().toUpperCase();
        String body = request.getBody() == null ? "" : request.getBody();
        HttpRequest.BodyPublisher publisher = needsBody(method) && !body.isBlank()
            ? HttpRequest.BodyPublishers.ofString(body)
            : HttpRequest.BodyPublishers.noBody();
        HttpRequest.Builder builder = HttpRequest.newBuilder(target)
            .timeout(requestTimeout)
            .method(method, publisher);
        Map<String, String> headers = request.getHeaders();
        if (headers != null) {
            headers.forEach((name, value) -> {
                if (name != null && !name.isBlank() && value != null && !HeaderMasker.isForbidden(name)) {
                    builder.header(name, value);
                }
            });
        }
        HttpClient client = request.isSkipTlsVerification() ? tlsSkipClient : httpClient;
        long nanoStart = System.nanoTime();
        try {
            HttpResponse<Void> response = client.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            double latencyMs = (System.nanoTime() - nanoStart) / 1_000_000.0;
            long completedAtMs = System.currentTimeMillis() - runStartMs;
            int status = response.statusCode();
            return new Observation(latencyMs, status, status >= 200 && status < 300, completedAtMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            double latencyMs = (System.nanoTime() - nanoStart) / 1_000_000.0;
            return new Observation(latencyMs, 0, false, System.currentTimeMillis() - runStartMs);
        } catch (Exception ex) {
            double latencyMs = (System.nanoTime() - nanoStart) / 1_000_000.0;
            return new Observation(latencyMs, 0, false, System.currentTimeMillis() - runStartMs);
        }
    }

    private static HttpClient buildTlsSkipClient(Duration connectTimeout) {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[]{ new X509TrustManager() {
                public void checkClientTrusted(X509Certificate[] c, String a) {}
                public void checkServerTrusted(X509Certificate[] c, String a) {}
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            }}, null);
            return HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .sslContext(ctx)
                .build();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to build TLS-skip HttpClient", e);
        }
    }

    private static boolean needsBody(String method) {
        return !method.equals("GET") && !method.equals("HEAD") && !method.equals("DELETE");
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
