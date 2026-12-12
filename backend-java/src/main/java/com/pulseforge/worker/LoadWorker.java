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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

@Component
public class LoadWorker {
    private static final Logger log = LoggerFactory.getLogger(LoadWorker.class);

    private final HttpClient httpClient;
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
        this.demoServiceUrl = demoServiceUrl;
        this.requestTimeout = Duration.ofSeconds(requestTimeoutSeconds);
        this.allowAnyHost = allowAnyHost;
    }

    // Package-private convenience constructor for unit tests.
    LoadWorker(HttpClient httpClient, String demoServiceUrl, int requestTimeoutSeconds) {
        this(httpClient, demoServiceUrl, requestTimeoutSeconds, true);
    }

    public List<Observation> execute(Run run, Consumer<List<Observation>> onProgress) {
        RunRequest request = run.getRequest();
        URI target = TargetRewriter.resolve(request.getUrl(), demoServiceUrl, allowAnyHost);
        int users = Math.max(1, request.getUsers());
        int durationSeconds = Math.max(1, request.getDurationSeconds());
        Pattern pattern = Pattern.fromValue(request.getPattern());
        Instant runStart = Instant.now();
        Instant deadline = runStart.plusSeconds(durationSeconds);
        ConcurrentLinkedQueue<Observation> observations = new ConcurrentLinkedQueue<>();

        log.info("Executing run {} against {} with {} VUs for {}s ({})", run.getId(), target, users, durationSeconds, pattern);

        try (ExecutorService vus = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>(users);
            for (int i = 0; i < users; i++) {
                PatternScheduler.VuSchedule sched = PatternScheduler.schedule(pattern, i, users, durationSeconds);
                futures.add(vus.submit(() -> driveVu(target, request, runStart, sched.startMs(), sched.stopMs(), observations)));
            }
            Instant nextSnapshot = Instant.now().plusSeconds(1);
            while (Instant.now().isBefore(deadline)) {
                sleepQuietly(100);
                if (onProgress != null && Instant.now().isAfter(nextSnapshot)) {
                    onProgress.accept(List.copyOf(observations));
                    nextSnapshot = Instant.now().plusSeconds(1);
                }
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

        List<Observation> collected = List.copyOf(observations);
        if (onProgress != null) onProgress.accept(collected);
        log.info("Run {} collected {} observations", run.getId(), collected.size());
        return collected;
    }

    private void driveVu(
        URI target,
        RunRequest request,
        Instant runStart,
        long startMs,
        long stopMs,
        ConcurrentLinkedQueue<Observation> observations
    ) {
        long waitMs = startMs - Duration.between(runStart, Instant.now()).toMillis();
        if (waitMs > 0) sleepQuietly(waitMs);

        Instant deadline = runStart.plusMillis(stopMs);
        while (Instant.now().isBefore(deadline) && !Thread.currentThread().isInterrupted()) {
            observations.add(send(target, request));
            if (request.getThinkTimeMs() > 0) {
                sleepQuietly(request.getThinkTimeMs());
            }
        }
    }

    Observation send(URI target, RunRequest request) {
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
        long started = System.nanoTime();
        try {
            HttpResponse<Void> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.discarding());
            double latencyMs = (System.nanoTime() - started) / 1_000_000.0;
            int status = response.statusCode();
            return new Observation(latencyMs, status, status >= 200 && status < 300);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return new Observation((System.nanoTime() - started) / 1_000_000.0, 0, false);
        } catch (Exception ex) {
            return new Observation((System.nanoTime() - started) / 1_000_000.0, 0, false);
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
