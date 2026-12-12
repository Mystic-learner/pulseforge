package com.pulseforge;

import com.pulseforge.model.RunRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ReportApiTest {

    @Autowired TestRestTemplate rest;
    @Autowired JdbcTemplate jdbc;

    // ── 1. unknown run → 404 ──────────────────────────────────────────────────

    @Test
    void unknown_run_gives_404() {
        ResponseEntity<String> r = rest.getForEntity("/api/runs/__none__/report", String.class);
        assertEquals(HttpStatus.NOT_FOUND, r.getStatusCode());
    }

    // ── 2. RUNNING run → 409 ──────────────────────────────────────────────────

    @Test
    void running_run_gives_409() {
        String id = createRun("running-test-" + uid());
        jdbc.update("UPDATE runs SET status='RUNNING', started_at=? WHERE id=?",
            Timestamp.from(Instant.now()), id);
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report", String.class);
        assertEquals(HttpStatus.CONFLICT, r.getStatusCode());
    }

    // ── 3. completed run → 200 with correct schema ────────────────────────────

    @Test
    void completed_run_returns_json() {
        String id = createCompletedRun("baseline-test-" + uid());
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        String body = r.getBody();
        assertNotNull(body);
        assertTrue(body.contains("\"schemaVersion\":\"1\""),    "missing schemaVersion");
        assertTrue(body.contains("\"ruleSetVersion\":\"1.0\""), "missing ruleSetVersion");
        assertTrue(body.contains("\"runId\":\"" + id + "\""),  "missing runId");
        assertTrue(body.contains("\"findings\":"),             "missing findings");
        assertFalse(body.contains("NaN"),      "JSON must not contain NaN");
        assertFalse(body.contains("Infinity"), "JSON must not contain Infinity");
    }

    // ── 4. HTML escaping ──────────────────────────────────────────────────────

    @Test
    void html_xss_name_is_escaped() {
        String id = createCompletedRun("<img src=x onerror=alert(1)>");
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report.html", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        String body = r.getBody();
        assertNotNull(body);
        assertFalse(body.contains("<img src=x"), "XSS payload must be escaped");
        assertFalse(body.contains("<script"), "must not contain script tags");
        assertTrue(body.contains("&lt;img"), "escaped form must be present");
    }

    // ── 5. URL query value redaction ──────────────────────────────────────────

    @Test
    void url_query_values_are_redacted() {
        String id = createCompletedRun("url-redact-" + uid());
        // Inject a secret into the resolved_url column
        jdbc.update("UPDATE runs SET resolved_url='http://localhost/api?token=SECRET' WHERE id=?", id);

        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report.html", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        String body = r.getBody();
        assertNotNull(body);
        assertFalse(body.contains("SECRET"), "secret must be redacted");
        assertTrue(body.contains("\u2022\u2022\u2022") || body.contains("•••"),
            "redaction marker must appear");
    }

    // ── 6. No external URLs in HTML ───────────────────────────────────────────

    @Test
    void html_has_no_external_urls() {
        String id = createCompletedRun("ext-url-" + uid());
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report.html", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        String body = r.getBody();
        assertNotNull(body);
        // Check no src/href pointing at external http(s)
        assertFalse(body.matches("(?s).*\\b(src|href)\\s*=\\s*\"https?://.*"),
            "HTML must not load external resources");
    }

    // ── 7. No script tags ─────────────────────────────────────────────────────

    @Test
    void html_has_no_script_tags() {
        String id = createCompletedRun("no-script-" + uid());
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report.html", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertFalse(r.getBody().contains("<script"), "must not contain <script");
    }

    // ── 8. FAILED run → partial report ────────────────────────────────────────

    @Test
    void failed_run_gives_partial_report() {
        String id = createRun("failed-test-" + uid());
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
            UPDATE runs SET status='FAILED', started_at=?, finished_at=?,
            failure_reason='connection refused',
            request_count=5, success_count=0, error_count=5,
            error_rate=1.0, samples_complete=false
            WHERE id=?""", now, now, id);
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertTrue(r.getBody().contains("\"partial\":true"), "failed run must be partial");
    }

    // ── 9. CANCELLED run → partial report ────────────────────────────────────

    @Test
    void cancelled_run_gives_partial_report() {
        String id = createRun("cancelled-test-" + uid());
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("""
            UPDATE runs SET status='CANCELLED', started_at=?, finished_at=?,
            failure_reason='Cancelled by user',
            request_count=50, success_count=48, error_count=2,
            p50_ms=50, p95_ms=100, p99_ms=150, avg_latency_ms=55, throughput=5.0, error_rate=0.04,
            samples_complete=false
            WHERE id=?""", now, now, id);
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        assertTrue(r.getBody().contains("\"partial\":true"), "cancelled run must be partial");
    }

    // ── 10. Reproducible ──────────────────────────────────────────────────────

    @Test
    void report_is_reproducible() {
        String id = createCompletedRun("repro-" + uid());
        ResponseEntity<Map> r1 = rest.getForEntity("/api/runs/" + id + "/report", Map.class);
        ResponseEntity<Map> r2 = rest.getForEntity("/api/runs/" + id + "/report", Map.class);
        assertEquals(HttpStatus.OK, r1.getStatusCode());
        assertEquals(HttpStatus.OK, r2.getStatusCode());
        // findings and keyNumbers must be identical
        assertEquals(r1.getBody().get("findings"),   r2.getBody().get("findings"));
        assertEquals(r1.getBody().get("keyNumbers"), r2.getBody().get("keyNumbers"));
    }

    // ── 11. Markdown endpoint ─────────────────────────────────────────────────

    @Test
    void markdown_endpoint_works() {
        String id = createCompletedRun("md-test-" + uid());
        ResponseEntity<String> r = rest.getForEntity("/api/runs/" + id + "/report.md", String.class);
        assertEquals(HttpStatus.OK, r.getStatusCode());
        MediaType ct = r.getHeaders().getContentType();
        assertNotNull(ct);
        assertTrue(ct.toString().contains("markdown") || ct.toString().contains("text"),
            "Content-Type should contain 'markdown' or 'text', got: " + ct);
        String body = r.getBody();
        assertNotNull(body);
        assertTrue(body.contains("##"), "Markdown must contain ## heading");
        assertTrue(body.contains("Requests"), "Markdown must contain key numbers");
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Creates a QUEUED run via REST. Returns the run id. */
    private String createRun(String name) {
        RunRequest req = new RunRequest();
        req.setName(name);
        req.setUrl("http://localhost:8080/api/health");
        req.setMethod("GET");
        req.setUsers(5);
        req.setDurationSeconds(10);
        req.setPattern("BASELINE");
        req.setThinkTimeMs(0);
        ResponseEntity<Map> r = rest.postForEntity("/api/runs", req, Map.class);
        assertEquals(HttpStatus.OK, r.getStatusCode(), "createRun failed: " + r.getBody());
        return (String) r.getBody().get("id");
    }

    /** Creates a COMPLETED run with realistic metrics directly in the DB. */
    private String createCompletedRun(String name) {
        String id = createRun(name);
        Timestamp start = Timestamp.from(Instant.now().minusSeconds(30));
        Timestamp end   = Timestamp.from(Instant.now());
        jdbc.update("""
            UPDATE runs SET
              status='COMPLETED', started_at=?, finished_at=?,
              resolved_url='http://localhost:8080/api/health',
              request_count=200, success_count=198, error_count=2,
              p50_ms=50.0, p95_ms=100.0, p99_ms=150.0, avg_latency_ms=55.0,
              throughput=6.5, error_rate=0.01, samples_complete=true
            WHERE id=?""", start, end, id);
        return id;
    }

    private static String uid() {
        return java.util.UUID.randomUUID().toString().substring(0, 8);
    }
}
