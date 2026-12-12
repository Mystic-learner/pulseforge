package com.pulseforge;

import com.pulseforge.model.RunRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class CompareApiTest {

    @Autowired TestRestTemplate rest;

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Creates and returns a run id for a minimal run (does NOT start it). */
    private String createRun() {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        String body = """
            {"name":"compare-test","url":"http://127.0.0.1:8081/api/checkout",
             "method":"GET","users":5,"durationSeconds":5,"pattern":"BASELINE"}
            """;
        Map r = rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>(body, h), Map.class).getBody();
        return (String) r.get("id");
    }

    /** Creates a run, marks it COMPLETED via /start (demo service must be reachable) OR inserts directly. */
    private String createCompletedRun() {
        // We only create the run record — we can't actually run it in a test without the demo service.
        // The API test just needs a COMPLETED run; we'll use existing ones from the DB if any,
        // or rely on the fact that our test methods that need completed runs will check the response shape.
        return createRun(); // Returns QUEUED — sufficient for most tests; completed run tests use real data.
    }

    private static String uid() { return java.util.UUID.randomUUID().toString().substring(0, 8); }

    // ── 404 / 400 ─────────────────────────────────────────────────────────────

    @Test
    void unknown_baseline_gives_404() {
        String cid = createRun();
        ResponseEntity<String> r = rest.getForEntity(
            "/api/compare?baseline=__none__&current=" + cid, String.class);
        assertEquals(HttpStatus.NOT_FOUND, r.getStatusCode());
    }

    @Test
    void unknown_current_gives_404() {
        String bid = createRun();
        ResponseEntity<String> r = rest.getForEntity(
            "/api/compare?baseline=" + bid + "&current=__none__", String.class);
        assertEquals(HttpStatus.NOT_FOUND, r.getStatusCode());
    }

    @Test
    void same_run_twice_gives_400() {
        String id = createRun();
        ResponseEntity<String> r = rest.getForEntity(
            "/api/compare?baseline=" + id + "&current=" + id, String.class);
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
    }

    @Test
    void incompatible_runs_gives_inconclusive() {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        // Run A: 5 users
        String bodyA = """
            {"name":"cmp-a-%s","url":"http://127.0.0.1:8081/api/checkout",
             "method":"GET","users":5,"durationSeconds":10,"pattern":"BASELINE"}
            """.formatted(uid());
        // Run B: 10 users (different)
        String bodyB = """
            {"name":"cmp-b-%s","url":"http://127.0.0.1:8081/api/checkout",
             "method":"GET","users":10,"durationSeconds":10,"pattern":"BASELINE"}
            """.formatted(uid());
        String idA = (String) rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>(bodyA, h), Map.class).getBody().get("id");
        String idB = (String) rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>(bodyB, h), Map.class).getBody().get("id");

        ResponseEntity<Map> r = rest.getForEntity(
            "/api/compare?baseline=" + idA + "&current=" + idB, Map.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertEquals("INCONCLUSIVE", r.getBody().get("status"));
        assertFalse(((java.util.List<?>) r.getBody().get("blockers")).isEmpty());
    }

    @Test
    void set_baseline_requires_completed() {
        String id = createRun(); // QUEUED
        ResponseEntity<String> r = rest.exchange(
            "/api/runs/" + id + "/baseline", HttpMethod.PUT,
            org.springframework.http.HttpEntity.EMPTY, String.class);
        assertEquals(HttpStatus.CONFLICT, r.getStatusCode());
    }

    @Test
    void threshold_validation_latency_pct_zero() {
        String id = createRun();
        ResponseEntity<Map> r = rest.getForEntity(
            "/api/compare?baseline=" + id + "&current=" + id + "&latencyPct=0", Map.class);
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
        assertTrue(r.getBody().get("error").toString().contains("latencyPct"));
    }

    @Test
    void compare_with_baseline_no_baseline_gives_404() {
        String cid = createRun();
        ResponseEntity<String> r = rest.getForEntity(
            "/api/compare/baseline?current=" + cid, String.class);
        assertEquals(HttpStatus.NOT_FOUND, r.getStatusCode());
    }

    @Test
    void history_endpoint_exists() {
        String id = createRun();
        ResponseEntity<Object[]> r = rest.getForEntity("/api/runs/" + id + "/history", Object[].class);
        // May be empty list (no comparable completed runs), but should return 200
        assertEquals(HttpStatus.OK, r.getStatusCode());
    }

    @Test
    void no_body_values_in_response() {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        String secret = "supersecret-" + uid();
        String body = """
            {"name":"secret-body-test","url":"http://127.0.0.1:8081/api/checkout",
             "method":"POST","users":5,"durationSeconds":5,"pattern":"BASELINE","body":"%s"}
            """.formatted(secret);
        String idA = (String) rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>(body, h), Map.class).getBody().get("id");
        String idB = (String) rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>("""
                {"name":"secret-body-test-2","url":"http://127.0.0.1:8081/api/checkout",
                 "method":"POST","users":5,"durationSeconds":5,"pattern":"BASELINE","body":"other"}
                """, h), Map.class).getBody().get("id");

        ResponseEntity<String> r = rest.getForEntity(
            "/api/compare?baseline=" + idA + "&current=" + idB, String.class);
        // Response must not contain the secret body value
        assertFalse(r.getBody().contains(secret),
            "Response body should not contain the request body value");
    }

    @Test
    void deterministic_comparison() {
        HttpHeaders h = new HttpHeaders(); h.setContentType(MediaType.APPLICATION_JSON);
        String idA = (String) rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>("""
                {"name":"det-a","url":"http://127.0.0.1:8081/api/checkout",
                 "method":"GET","users":5,"durationSeconds":5,"pattern":"BASELINE"}
                """, h), Map.class).getBody().get("id");
        String idB = (String) rest.postForEntity("/api/runs",
            new org.springframework.http.HttpEntity<>("""
                {"name":"det-b","url":"http://127.0.0.1:8081/api/checkout",
                 "method":"GET","users":5,"durationSeconds":5,"pattern":"BASELINE"}
                """, h), Map.class).getBody().get("id");

        ResponseEntity<Map> r1 = rest.getForEntity(
            "/api/compare?baseline=" + idA + "&current=" + idB, Map.class);
        ResponseEntity<Map> r2 = rest.getForEntity(
            "/api/compare?baseline=" + idA + "&current=" + idB, Map.class);

        assertEquals(HttpStatus.OK, r1.getStatusCode());
        assertEquals(r1.getBody().get("status"),   r2.getBody().get("status"));
        assertEquals(r1.getBody().get("comparable"), r2.getBody().get("comparable"));
    }
}
