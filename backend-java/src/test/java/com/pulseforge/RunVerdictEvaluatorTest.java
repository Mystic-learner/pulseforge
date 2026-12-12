package com.pulseforge;

import com.pulseforge.model.Metrics;
import com.pulseforge.model.RuleResult;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.model.SloRules;
import com.pulseforge.worker.RunVerdictEvaluator;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RunVerdictEvaluatorTest {

    private static final SloRules SLO = SloRules.of(300.0, null, 0.05, null, 50);

    // ── no SLO ───────────────────────────────────────────────────────────────

    @Test
    void noSloReturnsNullVerdict() {
        RunVerdict v = RunVerdictEvaluator.evaluate(null, metrics(100, 100.0, 0.01), RunStatus.COMPLETED);
        assertNull(v.verdict());
        assertTrue(v.finalVerdict());
        assertTrue(v.rules().isEmpty());
    }

    // ── PASS / FAIL on exact limits ──────────────────────────────────────────

    @Test
    void exactlyAtP95LimitPasses() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 300.0, 0.01), RunStatus.COMPLETED);
        assertEquals("PASS", v.verdict());
        assertEquals("PASS", ruleFor(v, "p95Ms").result());
    }

    @Test
    void oneAboveP95LimitFails() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 300.001, 0.01), RunStatus.COMPLETED);
        assertEquals("FAIL", v.verdict());
        assertEquals("FAIL", ruleFor(v, "p95Ms").result());
        assertNotNull(v.reason());
    }

    @Test
    void exactlyAtErrorRateLimitPasses() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 100.0, 0.05), RunStatus.COMPLETED);
        assertEquals("PASS", v.verdict());
        assertEquals("PASS", ruleFor(v, "maxErrorRate").result());
    }

    @Test
    void oneAboveErrorRateFails() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 100.0, 0.051), RunStatus.COMPLETED);
        assertEquals("FAIL", v.verdict());
        assertEquals("FAIL", ruleFor(v, "maxErrorRate").result());
    }

    @Test
    void throughputExactlyAtMinPasses() {
        SloRules slo = SloRules.of(null, null, null, 10.0, 50);
        RunVerdict v = RunVerdictEvaluator.evaluate(slo, metricsWithThroughput(100, 10.0), RunStatus.COMPLETED);
        assertEquals("PASS", v.verdict());
    }

    @Test
    void throughputBelowMinFails() {
        SloRules slo = SloRules.of(null, null, null, 10.0, 50);
        RunVerdict v = RunVerdictEvaluator.evaluate(slo, metricsWithThroughput(100, 9.99), RunStatus.COMPLETED);
        assertEquals("FAIL", v.verdict());
        assertEquals("FAIL", ruleFor(v, "minThroughput").result());
    }

    // ── NO_DATA from null measured ────────────────────────────────────────────

    @Test
    void nullP95MeasuredGivesNoDataRule() {
        Metrics m = metrics(100, null, 0.01);
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, m, RunStatus.COMPLETED);
        // p95 NO_DATA but errorRate passes → still PASS overall (no rule fails)
        assertEquals("NO_DATA", ruleFor(v, "p95Ms").result());
    }

    // ── insufficient requests ─────────────────────────────────────────────────

    @Test
    void belowMinRequestsGivesNoData() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(49, 100.0, 0.01), RunStatus.COMPLETED);
        assertEquals("NO_DATA", v.verdict());
        assertTrue(v.reason().contains("49"));
        assertTrue(v.reason().contains("50"));
    }

    @Test
    void exactlyAtMinRequestsIsNotNoData() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(50, 100.0, 0.01), RunStatus.COMPLETED);
        assertEquals("PASS", v.verdict());
    }

    // ── FAILED / CANCELLED ───────────────────────────────────────────────────

    @Test
    void failedRunWithBreachingRuleGivesFailPartial() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 999.0, 0.01), RunStatus.FAILED);
        assertEquals("FAIL", v.verdict());
        assertTrue(v.partial());
        assertTrue(v.finalVerdict());
    }

    @Test
    void cancelledRunWithBreachingRuleGivesFailPartial() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 999.0, 0.01), RunStatus.CANCELLED);
        assertEquals("FAIL", v.verdict());
        assertTrue(v.partial());
    }

    @Test
    void failedRunWithAllPassingGivesNoDataNeverPass() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 100.0, 0.01), RunStatus.FAILED);
        assertEquals("NO_DATA", v.verdict());
        assertFalse(v.partial());
        assertEquals("run did not complete", v.reason());
    }

    // ── RUNNING ───────────────────────────────────────────────────────────────

    @Test
    void runningRunIsFinalFalse() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 100.0, 0.01), RunStatus.RUNNING);
        assertFalse(v.finalVerdict());
        assertEquals("PASS", v.verdict());
    }

    @Test
    void runningRunCanBeFailFinalFalse() {
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 999.0, 0.01), RunStatus.RUNNING);
        assertFalse(v.finalVerdict());
        assertEquals("FAIL", v.verdict());
        assertFalse(v.partial());
    }

    // ── margin signs ─────────────────────────────────────────────────────────

    @Test
    void maxTypeNegativeMarginMeansHeadroom() {
        // p95 measured 150, limit 300 → margin = (150-300)/300*100 = -50 (headroom)
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 150.0, 0.01), RunStatus.COMPLETED);
        RuleResult r = ruleFor(v, "p95Ms");
        assertTrue(r.marginPct() < 0, "headroom should be negative margin");
    }

    @Test
    void maxTypePositiveMarginMeansBeyondLimit() {
        // p95 measured 450, limit 300 → margin = (450-300)/300*100 = +50
        RunVerdict v = RunVerdictEvaluator.evaluate(SLO, metrics(100, 450.0, 0.01), RunStatus.COMPLETED);
        RuleResult r = ruleFor(v, "p95Ms");
        assertTrue(r.marginPct() > 0, "exceeding limit should be positive margin");
        assertEquals(50.0, r.marginPct(), 0.01);
    }

    @Test
    void minTypePositiveMarginMeansBelowLimit() {
        // throughput measured 8, min 10 → margin = (10-8)/10*100 = +20 (shortfall)
        SloRules slo = SloRules.of(null, null, null, 10.0, 50);
        RunVerdict v = RunVerdictEvaluator.evaluate(slo, metricsWithThroughput(100, 8.0), RunStatus.COMPLETED);
        RuleResult r = ruleFor(v, "minThroughput");
        assertTrue(r.marginPct() > 0);
        assertEquals(20.0, r.marginPct(), 0.01);
    }

    // ── SloRules validation ───────────────────────────────────────────────────

    @Test
    void noRuleSetThrows400() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> SloRules.of(null, null, null, null, 50));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void p99LessThanP95Throws400() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> SloRules.of(300.0, 200.0, null, null, 50));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("p99Ms"));
    }

    @Test
    void errorRateAboveOneThrows400() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> SloRules.of(null, null, 1.01, null, 50));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    void minRequestsBelowTenThrows400() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> SloRules.of(300.0, null, null, null, 9));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static Metrics metrics(int requests, Double p95Ms, Double errorRate) {
        Metrics m = new Metrics();
        m.setRequestCount(requests);
        m.setSuccessCount((int)(requests * (1 - (errorRate != null ? errorRate : 0))));
        m.setErrorCount(requests - m.getSuccessCount());
        m.setP95Ms(p95Ms);
        m.setP99Ms(p95Ms != null ? p95Ms * 1.1 : null);
        m.setAvgLatencyMs(p95Ms != null ? p95Ms * 0.7 : null);
        m.setErrorRate(errorRate);
        m.setThroughput(requests > 0 ? (double) requests / 30.0 : null);
        return m;
    }

    private static Metrics metricsWithThroughput(int requests, double throughput) {
        Metrics m = metrics(requests, 100.0, 0.01);
        m.setThroughput(throughput);
        return m;
    }

    private static RuleResult ruleFor(RunVerdict v, String ruleName) {
        return v.rules().stream().filter(r -> ruleName.equals(r.rule())).findFirst()
            .orElseThrow(() -> new AssertionError("no rule named " + ruleName));
    }
}
