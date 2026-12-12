package com.pulseforge;

import com.pulseforge.model.RunRequest;
import com.pulseforge.model.StepPlan;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.web.client.TestRestTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class StepsApiTest {

    @Autowired
    private TestRestTemplate rest;

    // ── 404 for unknown run ───────────────────────────────────────────────────

    @Test
    void stepsEndpointReturns404ForUnknownRun() {
        ResponseEntity<String> resp = rest.getForEntity("/api/runs/no-such-run/steps", String.class);
        assertEquals(HttpStatus.NOT_FOUND, resp.getStatusCode());
    }

    // ── plain load run returns empty steps ────────────────────────────────────

    @Test
    void stepsEndpointReturnsEmptyStepsForPlainLoadRun() {
        RunRequest req = new RunRequest();
        req.setUrl("http://127.0.0.1:8081/api/checkout");
        req.setMethod("GET");
        req.setUsers(2);
        req.setDurationSeconds(1);
        req.setPattern("baseline");

        ResponseEntity<Map> created = rest.postForEntity("/api/runs", req, Map.class);
        assertEquals(HttpStatus.OK, created.getStatusCode());
        String id = String.valueOf(created.getBody().get("id"));

        @SuppressWarnings("unchecked")
        ResponseEntity<Map> steps = rest.getForEntity("/api/runs/" + id + "/steps", Map.class);
        assertEquals(HttpStatus.OK, steps.getStatusCode());
        assertNull(steps.getBody().get("plan"), "plain run should have null plan");
        List<?> stepList = (List<?>) steps.getBody().get("steps");
        assertNotNull(stepList);
        assertEquals(0, stepList.size(), "plain run should have no steps");
    }

    // ── step run persists the plan ────────────────────────────────────────────

    @Test
    void stepsEndpointReturnsPlanForStepRun() {
        StepPlan plan = StepPlan.of(10, 10, 15, 3, 50, 100.0, 0.10, 10, 2, 0, 600);
        RunRequest req = new RunRequest();
        req.setUrl("http://127.0.0.1:8081/api/checkout");
        req.setMethod("GET");
        req.setStepPlan(plan);

        ResponseEntity<Map> created = rest.postForEntity("/api/runs", req, Map.class);
        assertEquals(HttpStatus.OK, created.getStatusCode(),
            "step run creation failed: " + created.getBody());
        String id = String.valueOf(created.getBody().get("id"));

        @SuppressWarnings("unchecked")
        ResponseEntity<Map> steps = rest.getForEntity("/api/runs/" + id + "/steps", Map.class);
        assertEquals(HttpStatus.OK, steps.getStatusCode());

        Map<?, ?> returnedPlan = (Map<?, ?>) steps.getBody().get("plan");
        assertNotNull(returnedPlan, "step run should return its plan");
        assertEquals(10,  returnedPlan.get("startUsers"));
        assertEquals(10,  returnedPlan.get("stepUsers"));
        assertEquals(50,  returnedPlan.get("maxUsers"));
        assertEquals(100.0, ((Number) returnedPlan.get("sloP95Ms")).doubleValue(), 0.001);

        List<?> stepList = (List<?>) steps.getBody().get("steps");
        assertNotNull(stepList);
        assertEquals(0, stepList.size(), "unstarted step run should have no steps yet");
    }

    // ── step run validation errors ────────────────────────────────────────────

    @Test
    void invalidStepPlanReturns400() {
        // sloP95Ms=0 → invalid
        RunRequest req = new RunRequest();
        req.setUrl("http://127.0.0.1:8081/api/checkout");
        req.setMethod("GET");
        // Build plan with invalid sloP95Ms via raw JSON
        // Use TestRestTemplate with raw JSON body
        String body = """
            {
              "url":"http://127.0.0.1:8081/api/checkout",
              "method":"GET",
              "stepPlan":{
                "startUsers":10,"stepUsers":10,"stepDurationSec":15,"warmupSec":3,
                "maxUsers":50,"sloP95Ms":0,"sloMaxErrorRate":0.10,
                "minRequestsPerStep":10,"confirmSteps":2,"thinkTimeMs":0
              }
            }
            """;
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        ResponseEntity<String> resp = rest.postForEntity(
            "/api/runs",
            new org.springframework.http.HttpEntity<>(body, headers),
            String.class
        );
        assertEquals(HttpStatus.BAD_REQUEST, resp.getStatusCode());
        assertTrue(resp.getBody().contains("slo.p95Ms"), "error body should name the bad field");
    }
}
