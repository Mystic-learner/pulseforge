package com.pulseforge;

import com.pulseforge.model.Observation;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunStatus;
import com.pulseforge.worker.LoadWorker;
import com.pulseforge.worker.TargetRewriter;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class RealLoadWorkerTest {

    @Test
    void executesRealHttpRequestsAndRecordsObservedLatencies() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/checkout", exchange -> {
            hits.incrementAndGet();
            byte[] body = "{\"ok\":true}".getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
            LoadWorker worker = new LoadWorker(client, "http://127.0.0.1:" + port, 2);
            RunRequest request = new RunRequest();
            request.setUrl("http://127.0.0.1:" + port + "/api/checkout");
            request.setMethod("GET");
            request.setUsers(2);
            request.setDurationSeconds(1);
            request.setPattern("BASELINE");
            Run run = new Run("run-test", request, RunStatus.RUNNING, null, Instant.now());
            CopyOnWriteArrayList<Observation> observations = new CopyOnWriteArrayList<>();
            worker.execute(run, observations::add, new AtomicBoolean(false));
            assertTrue(observations.size() >= 1);
            assertEquals(observations.size(), hits.get());
            assertTrue(observations.stream().allMatch(Observation::success));
            assertTrue(observations.stream().allMatch(o -> o.latencyMs() >= 0));
            assertTrue(observations.stream().allMatch(o -> o.completedAtMs() >= 0));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsNonHttpTargets() {
        assertThrows(IllegalArgumentException.class, () -> TargetRewriter.requireHttp("file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> TargetRewriter.requireHttp("javascript:alert(1)"));
    }

    @Test
    void rejectsLinkLocalAddresses() {
        assertThrows(IllegalArgumentException.class, () -> TargetRewriter.requireHttp("http://169.254.169.254/latest/meta-data/"));
    }

    @Test
    void rewritesLocalhostDemoPortToDemoService() {
        URI resolved = TargetRewriter.resolve("http://localhost:8081/api/checkout", "http://demo-service:8081");
        assertEquals("demo-service", resolved.getHost());
        assertEquals("/api/checkout", resolved.getPath());
    }

    @Test
    void rejectsOtherLoopbackPortInsideDocker() {
        // localhost:9000 is NOT the demo port; inside Docker this means the container itself.
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
            () -> TargetRewriter.resolve("http://localhost:9000/api/data", "http://demo-service:8081"));
        assertTrue(ex.getMessage().contains("host.docker.internal"));
    }

    @Test
    void passesLoopbackThroughWhenRunningOutsideDocker() {
        // When demo service is also loopback we're outside Docker — no rewrite, no error.
        URI resolved = TargetRewriter.resolve("http://localhost:9000/api/data", "http://localhost:9000");
        assertEquals("localhost", resolved.getHost());
        assertEquals(9000, resolved.getPort());
    }
}
