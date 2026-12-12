package com.pulseforge;

import com.pulseforge.controller.SloProfileController.SloProfileRequest;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.StepPlan;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SloProfileApiTest {
    @Autowired TestRestTemplate rest;

    // ── create ────────────────────────────────────────────────────────────────

    @Test
    void createProfileReturns200() {
        ResponseEntity<Map> r = rest.postForEntity("/api/slo-profiles", body("checkout-slo-" + uid(), 300.0), Map.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertNotNull(r.getBody().get("id"));
        assertEquals(300.0, ((Number) r.getBody().get("p95Ms")).doubleValue(), 0.001);
    }

    @Test
    void duplicateNameCaseInsensitiveReturns400() {
        String name = "dup-slo-" + uid();
        rest.postForEntity("/api/slo-profiles", body(name, 300.0), Map.class);
        ResponseEntity<String> r2 = rest.postForEntity("/api/slo-profiles",
            body(name.toUpperCase(), 300.0), String.class);
        assertEquals(HttpStatus.BAD_REQUEST, r2.getStatusCode());
        assertTrue(r2.getBody().contains("already exists"));
    }

    @Test
    void setDefaultUnsetsOldDefault() {
        String name1 = "def1-" + uid();
        String name2 = "def2-" + uid();
        SloProfileRequest b1 = body(name1, 300.0); b1.isDefault = true;
        SloProfileRequest b2 = body(name2, 400.0); b2.isDefault = false;
        Map p1 = rest.postForEntity("/api/slo-profiles", b1, Map.class).getBody();
        Map p2 = rest.postForEntity("/api/slo-profiles", b2, Map.class).getBody();
        // Set p2 as default
        rest.postForEntity("/api/slo-profiles/" + p2.get("id") + "/default", null, Void.class);
        // List and check only p2 is default
        Map[] all = rest.getForObject("/api/slo-profiles", Map[].class);
        for (Map p : all) {
            if (p.get("id").equals(p2.get("id")))
                assertTrue((Boolean) p.get("isDefault"), "p2 should be default");
            else if (p.get("id").equals(p1.get("id")))
                assertFalse((Boolean) p.get("isDefault"), "p1 should no longer be default");
        }
    }

    @Test
    void deleteDefaultLeavesNone() {
        String name = "del-def-" + uid();
        SloProfileRequest b = body(name, 300.0); b.isDefault = true;
        Map p = rest.postForEntity("/api/slo-profiles", b, Map.class).getBody();
        rest.postForEntity("/api/slo-profiles/" + p.get("id") + "/default", null, Void.class);
        rest.delete("/api/slo-profiles/" + p.get("id"));
        Map[] all = rest.getForObject("/api/slo-profiles", Map[].class);
        for (Map profile : all) {
            assertFalse((Boolean) profile.get("isDefault"), "no default after delete");
        }
    }

    @Test
    void unknownProfileReturns404() {
        ResponseEntity<String> r = rest.getForEntity("/api/slo-profiles/__none__/preview", String.class);
        assertEquals(HttpStatus.NOT_FOUND, r.getStatusCode());
    }

    @Test
    void sloOnStepPlanRunReturns400() {
        StepPlan plan = StepPlan.of(10, 10, 15, 3, 50, 100.0, 0.10, 10, 2, 0, 600);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = """
            {
              "url":"http://127.0.0.1:8081/api/checkout","method":"GET",
              "stepPlan":{"startUsers":10,"stepUsers":10,"stepDurationSec":15,"warmupSec":3,
                "maxUsers":50,"sloP95Ms":100.0,"sloMaxErrorRate":0.10,
                "minRequestsPerStep":10,"confirmSteps":2,"thinkTimeMs":0},
              "sloP95Ms":300.0,"sloMaxErrorRate":0.05,"sloMinRequests":50
            }
            """;
        ResponseEntity<String> r = rest.postForEntity("/api/runs",
            new HttpEntity<>(body, headers), String.class);
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
        assertTrue(r.getBody().contains("slo"));
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static SloProfileRequest body(String name, double p95Ms) {
        SloProfileRequest b = new SloProfileRequest();
        b.name = name;
        b.p95Ms = p95Ms;
        b.maxErrorRate = 0.05;
        b.minRequests = 50;
        return b;
    }

    private static String uid() {
        return java.util.UUID.randomUUID().toString().substring(0, 8);
    }
}
