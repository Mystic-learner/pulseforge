package com.pulseforge;

import com.pulseforge.model.RunRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class RunVerdictApiTest {

    @Autowired TestRestTemplate rest;

    // ── 404 ───────────────────────────────────────────────────────────────────

    @Test
    void unknownRunReturns404() {
        ResponseEntity<String> r = rest.getForEntity("/api/runs/__no-such-run__/verdict", String.class);
        assertEquals(HttpStatus.NOT_FOUND, r.getStatusCode());
    }

    // ── no SLO → verdict null ─────────────────────────────────────────────────

    @Test
    void runWithNoSloHasNullVerdict() {
        Map run = createRun(null, null);
        String id = (String) run.get("id");

        ResponseEntity<Map> r = rest.getForEntity("/api/runs/" + id + "/verdict", Map.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNull(r.getBody().get("verdict"));
        assertEquals(id, r.getBody().get("runId"));
    }

    // ── run with custom SLO persists snapshot ────────────────────────────────

    @Test
    void customSloStoredOnRun() {
        Map run = createRunWithSlo(300.0, 0.05);
        String id = (String) run.get("id");
        // The run object should contain the SLO snapshot
        Map fetched = rest.getForObject("/api/runs/" + id, Map.class);
        assertNotNull(fetched.get("slo"), "run should have slo field");
        Map slo = (Map) fetched.get("slo");
        assertEquals(300.0, ((Number) slo.get("p95Ms")).doubleValue(), 0.001);
    }

    // ── verdict endpoint returns NO_DATA for unstarted run ───────────────────

    @Test
    void unstartedRunWithSloReturnsNoData() {
        Map run = createRunWithSlo(300.0, 0.05);
        String id = (String) run.get("id");

        ResponseEntity<Map> r = rest.getForEntity("/api/runs/" + id + "/verdict", Map.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        // 0 requests < 50 minRequests → NO_DATA
        assertEquals("NO_DATA", r.getBody().get("verdict"));
        assertEquals(0, ((Number) r.getBody().get("requests")).intValue());
    }

    // ── what-if ───────────────────────────────────────────────────────────────

    @Test
    void whatIfReturnsAdHocTrue() {
        Map run = createRun(null, null);
        String id = (String) run.get("id");

        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        String body = """
            {"p95Ms":300.0,"maxErrorRate":0.05,"minRequests":10}
            """;
        ResponseEntity<Map> r = rest.postForEntity(
            "/api/runs/" + id + "/verdict/what-if",
            new HttpEntity<>(body, h), Map.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertTrue((Boolean) r.getBody().get("adHoc"));
        // 0 requests < 10 minRequests → NO_DATA
        assertEquals("NO_DATA", r.getBody().get("verdict"));
    }

    @Test
    void whatIfWithInvalidSloReturns400() {
        Map run = createRun(null, null);
        String id = (String) run.get("id");

        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        // no rules set
        String body = """
            {"minRequests":50}
            """;
        ResponseEntity<String> r = rest.postForEntity(
            "/api/runs/" + id + "/verdict/what-if",
            new HttpEntity<>(body, h), String.class);
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
    }

    // ── what-if rejected for step runs ───────────────────────────────────────

    @Test
    void whatIfOnStepRunReturns400() {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        String createBody = """
            {
              "url":"http://127.0.0.1:8081/api/checkout","method":"GET",
              "stepPlan":{"startUsers":10,"stepUsers":10,"stepDurationSec":15,"warmupSec":3,
                "maxUsers":50,"sloP95Ms":100.0,"sloMaxErrorRate":0.10,
                "minRequestsPerStep":10,"confirmSteps":2,"thinkTimeMs":0}
            }
            """;
        Map stepRun = rest.postForEntity("/api/runs",
            new HttpEntity<>(createBody, h), Map.class).getBody();
        String id = (String) stepRun.get("id");

        String whatIfBody = """
            {"p95Ms":300.0,"maxErrorRate":0.05,"minRequests":10}
            """;
        ResponseEntity<String> r = rest.postForEntity(
            "/api/runs/" + id + "/verdict/what-if",
            new HttpEntity<>(whatIfBody, h), String.class);
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
    }

    // ── verdict on runs list ──────────────────────────────────────────────────

    @Test
    void runsListIncludesVerdictField() {
        createRunWithSlo(300.0, 0.05); // ensure at least one SLO run exists
        Map[] runs = rest.getForObject("/api/runs", Map[].class);
        // Run objects should have a verdict key (may be null)
        for (Map r : runs) {
            assertTrue(r.containsKey("verdict") || !r.containsKey("slo"),
                "runs with slo should have verdict key");
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private Map createRun(Double p95Ms, Double maxErrorRate) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        String body = """
            {"url":"http://127.0.0.1:8081/api/checkout","method":"GET",
             "users":2,"durationSeconds":1,"pattern":"BASELINE"}
            """;
        return rest.postForEntity("/api/runs", new HttpEntity<>(body, h), Map.class).getBody();
    }

    private Map createRunWithSlo(double p95Ms, double maxErrorRate) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        String body = String.format("""
            {"url":"http://127.0.0.1:8081/api/checkout","method":"GET",
             "users":2,"durationSeconds":1,"pattern":"BASELINE",
             "sloP95Ms":%f,"sloMaxErrorRate":%f,"sloMinRequests":50}
            """, p95Ms, maxErrorRate);
        return rest.postForEntity("/api/runs", new HttpEntity<>(body, h), Map.class).getBody();
    }
}
