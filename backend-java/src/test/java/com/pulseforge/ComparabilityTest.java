package com.pulseforge;

import com.pulseforge.model.*;
import com.pulseforge.worker.ComparabilityChecker;
import com.pulseforge.worker.ComparabilityChecker.CheckResult;
import com.pulseforge.worker.RunFingerprint;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ComparabilityTest {

    private static final CompareThresholds T = CompareThresholds.defaults();

    // ── builder ───────────────────────────────────────────────────────────────

    private static Run makeRun(String id, RunStatus status, String method, String url,
                                int users, String pattern, int duration, int thinkTime) {
        Metrics m = new Metrics();
        m.setRequestCount(500);
        m.setSuccessCount(500);
        m.setErrorCount(0);
        m.setErrorRate(0.0);
        Run r = new Run();
        r.setId(id);
        RunRequest req = new RunRequest();
        req.setUrl(url);
        req.setMethod(method);
        req.setUsers(users);
        req.setDurationSeconds(duration);
        req.setPattern(pattern);
        req.setThinkTimeMs(thinkTime);
        req.setBody("");
        r.setRequest(req);
        r.setStatus(status);
        r.setMetrics(m);
        r.setCreatedAt(Instant.now());
        r.setResolvedUrl(url);
        r.setSamplesComplete(true);
        return r;
    }

    private static Run base() {
        return makeRun("b1", RunStatus.COMPLETED, "GET", "http://host/api/checkout", 10, "BASELINE", 30, 0);
    }

    private static Run cur() {
        return makeRun("c1", RunStatus.COMPLETED, "GET", "http://host/api/checkout", 10, "BASELINE", 30, 0);
    }

    // ── blockers ──────────────────────────────────────────────────────────────

    @Test
    void same_run_twice() {
        Run r = base(); r.setId("same");
        Run r2 = cur(); r2.setId("same");
        assertThrows(ResponseStatusException.class, () -> ComparabilityChecker.check(r, r2, T));
    }

    @Test
    void non_completed_baseline() {
        Run b = base(); b.setStatus(RunStatus.FAILED);
        CheckResult cr = ComparabilityChecker.check(b, cur(), T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("did not complete")));
    }

    @Test
    void non_completed_current() {
        Run c = cur(); c.setStatus(RunStatus.CANCELLED);
        CheckResult cr = ComparabilityChecker.check(base(), c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("did not complete")));
    }

    @Test
    void mode_mismatch() {
        Run b = base();
        Run c = cur();
        // give c a step plan
        StepPlan plan = new StepPlan(10, 10, 15, 3, 100, 500.0, 0.05, 50, 2, 0);
        c.getRequest().setStepPlan(plan);
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("breaking-point")));
    }

    @Test
    void different_method() {
        Run c = cur(); c.getRequest().setMethod("POST");
        CheckResult cr = ComparabilityChecker.check(base(), c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("HTTP method")));
    }

    @Test
    void different_path() {
        Run c = cur(); c.getRequest().setUrl("http://host/api/users");
        CheckResult cr = ComparabilityChecker.check(base(), c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("path")));
    }

    @Test
    void different_query() {
        Run b2 = makeRun("b2", RunStatus.COMPLETED, "GET", "http://host/api/checkout?a=1", 10, "BASELINE", 30, 0);
        Run c2 = makeRun("c2", RunStatus.COMPLETED, "GET", "http://host/api/checkout?b=2", 10, "BASELINE", 30, 0);
        CheckResult cr = ComparabilityChecker.check(b2, c2, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("query")));
    }

    @Test
    void different_body_hash() {
        Run b = base(); b.getRequest().setBody("body1");
        Run c = cur(); c.getRequest().setBody("body2");
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("body")));
    }

    @Test
    void different_users() {
        Run c = cur(); c.getRequest().setUsers(20);
        CheckResult cr = ComparabilityChecker.check(base(), c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("user count")));
    }

    @Test
    void different_pattern() {
        Run c = cur(); c.getRequest().setPattern("RAMP_UP");
        CheckResult cr = ComparabilityChecker.check(base(), c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("pattern")));
    }

    @Test
    void different_think_time() {
        Run c = cur(); c.getRequest().setThinkTimeMs(100);
        CheckResult cr = ComparabilityChecker.check(base(), c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("think time")));
    }

    @Test
    void duration_exceeds_20pct_blocked() {
        Run b = makeRun("b1", RunStatus.COMPLETED, "GET", "http://host/api/checkout", 10, "BASELINE", 30, 0);
        Run c = makeRun("c1", RunStatus.COMPLETED, "GET", "http://host/api/checkout", 10, "BASELINE", 37, 0);
        // 37/30 = ~23%, ratio = |37-30|/max(37,30) = 7/37 = 0.189.. wait: (37-30)/37=0.189 < 0.20
        // Let's use 38s: (38-30)/38 = 8/38 = 0.21 > 0.20
        c.getRequest().setDurationSeconds(38);
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("duration")));
    }

    @Test
    void duration_within_20pct_not_blocked() {
        Run b = makeRun("b1", RunStatus.COMPLETED, "GET", "http://host/api/checkout", 10, "BASELINE", 30, 0);
        Run c = makeRun("c1", RunStatus.COMPLETED, "GET", "http://host/api/checkout", 10, "BASELINE", 36, 0);
        // |36-30|/max = 6/36 = 0.167 < 0.20 → no blocker
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertFalse(cr.blockers().stream().anyMatch(s -> s.contains("duration")));
    }

    @Test
    void too_few_requests() {
        Run b = base(); b.getMetrics().setRequestCount(50); // < default 100
        CheckResult cr = ComparabilityChecker.check(b, cur(), T);
        assertTrue(cr.blockers().stream().anyMatch(s -> s.contains("Too few")));
    }

    // ── warnings ──────────────────────────────────────────────────────────────

    @Test
    void different_host_warning() {
        Run b = base(); b.setResolvedUrl("http://host1/api/checkout");
        Run c = cur(); c.setResolvedUrl("http://host2/api/checkout");
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertTrue(cr.warnings().stream().anyMatch(s -> s.contains("different hosts")));
    }

    @Test
    void runs_31_days_apart_warning() {
        Run b = base(); b.setCreatedAt(Instant.now().minusSeconds(32L * 86400));
        CheckResult cr = ComparabilityChecker.check(b, cur(), T);
        assertTrue(cr.warnings().stream().anyMatch(s -> s.contains("30 days")));
    }

    @Test
    void runs_30_days_apart_no_warning() {
        Run b = base(); b.setCreatedAt(Instant.now().minusSeconds(29L * 86400));
        CheckResult cr = ComparabilityChecker.check(b, cur(), T);
        assertFalse(cr.warnings().stream().anyMatch(s -> s.contains("days")));
    }

    @Test
    void header_names_differ_warning() {
        Run b = base(); b.getRequest().setHeaders(Map.of("X-Auth", "token"));
        Run c = cur(); c.getRequest().setHeaders(Map.of("X-Other", "value"));
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertTrue(cr.warnings().stream().anyMatch(s -> s.contains("header")));
    }

    @Test
    void slo_thresholds_differ_warning() {
        Run b = base(); b.setSlo(SloRules.of(100.0, null, 0.05, null, 50));
        Run c = cur(); c.setSlo(SloRules.of(200.0, null, 0.05, null, 50));
        CheckResult cr = ComparabilityChecker.check(b, c, T);
        assertTrue(cr.warnings().stream().anyMatch(s -> s.contains("SLO")));
    }

    @Test
    void incomplete_samples_warning() {
        Run b = base(); b.setSamplesComplete(false);
        CheckResult cr = ComparabilityChecker.check(b, cur(), T);
        assertTrue(cr.warnings().stream().anyMatch(s -> s.contains("incomplete")));
    }

    // ── fingerprint ───────────────────────────────────────────────────────────

    @Test
    void fingerprint_stable_method_case() {
        Run lower = base(); lower.getRequest().setMethod("get");
        Run upper = base(); upper.getRequest().setMethod("GET"); upper.setId("x");
        assertEquals(RunFingerprint.compute(lower), RunFingerprint.compute(upper));
    }

    @Test
    void fingerprint_different_users() {
        Run a = base(); a.getRequest().setUsers(5);
        Run b = base(); b.getRequest().setUsers(10); b.setId("x");
        assertNotEquals(RunFingerprint.compute(a), RunFingerprint.compute(b));
    }

    @Test
    void fingerprint_different_path() {
        Run a = base();
        Run b = makeRun("x", RunStatus.COMPLETED, "GET", "http://host/api/other", 10, "BASELINE", 30, 0);
        assertNotEquals(RunFingerprint.compute(a), RunFingerprint.compute(b));
    }

    @Test
    void legacy_run_no_crash() {
        Run r = new Run();
        r.setId("legacy");
        RunRequest req = new RunRequest();
        req.setUrl(null);
        req.setMethod(null);
        req.setBody(null);
        r.setRequest(req);
        r.setStatus(RunStatus.COMPLETED);
        assertDoesNotThrow(() -> RunFingerprint.compute(r));
    }
}
