package com.pulseforge;

import com.pulseforge.model.StepVerdict;
import com.pulseforge.model.StepVerdict.Verdict;
import com.pulseforge.worker.SloEvaluator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SloEvaluatorTest {

    private static final double BUDGET_MS  = 120.0;
    private static final double MAX_ERR    = 0.05;
    private static final int    MIN_REQ    = 50;

    // ── PASS ─────────────────────────────────────────────────────────────────

    @Test
    void passWhenBothUnderBudget() {
        StepVerdict v = eval(100, 100.0, 0.02);
        assertEquals(Verdict.PASS, v.verdict());
        assertNull(v.machineReason());
        assertNull(v.humanReason());
    }

    @Test
    void passWhenExactlyAtBudget() {
        // Equal to threshold is PASS, not FAIL
        StepVerdict p95Edge = eval(100, 120.0, 0.0);
        assertEquals(Verdict.PASS, p95Edge.verdict());

        StepVerdict errEdge = eval(100, 50.0, 0.05);
        assertEquals(Verdict.PASS, errEdge.verdict());
    }

    // ── FAIL p95 only ────────────────────────────────────────────────────────

    @Test
    void failWhenP95ExceedsBudget() {
        StepVerdict v = eval(100, 120.001, 0.02);
        assertEquals(Verdict.FAIL, v.verdict());
        assertEquals("p95_exceeded", v.machineReason());
        assertNotNull(v.humanReason());
        assertTrue(v.humanReason().contains("120.001") || v.humanReason().contains("120.001"),
            "human reason should include the measured value");
        assertTrue(v.humanReason().contains("120.000") || v.humanReason().contains("budget"),
            "human reason should include the budget");
    }

    // ── FAIL errors only ─────────────────────────────────────────────────────

    @Test
    void failWhenErrorRateExceedsMax() {
        StepVerdict v = eval(100, 50.0, 0.051);
        assertEquals(Verdict.FAIL, v.verdict());
        assertEquals("error_rate_exceeded", v.machineReason());
        assertNotNull(v.humanReason());
        assertTrue(v.humanReason().contains("0.0510") || v.humanReason().contains("0.051"),
            "human reason should include the observed error rate");
    }

    // ── FAIL both ────────────────────────────────────────────────────────────

    @Test
    void failWhenBothExceeded() {
        StepVerdict v = eval(100, 200.0, 0.10);
        assertEquals(Verdict.FAIL, v.verdict());
        assertEquals("p95_and_error_rate_exceeded", v.machineReason());
        assertNotNull(v.humanReason());
        assertTrue(v.humanReason().contains("p95") && v.humanReason().contains("error rate"),
            "human reason should mention both failures");
    }

    // ── NO_DATA ──────────────────────────────────────────────────────────────

    @Test
    void noDataWhenRequestsBelowMinimum() {
        StepVerdict v = eval(MIN_REQ - 1, 50.0, 0.0);
        assertEquals(Verdict.NO_DATA, v.verdict());
        assertNull(v.machineReason());
        assertNull(v.humanReason());
    }

    @Test
    void noDataWhenRequestsIsZero() {
        StepVerdict v = eval(0, null, null);
        assertEquals(Verdict.NO_DATA, v.verdict());
    }

    @Test
    void noDataWhenP95IsNull() {
        StepVerdict v = eval(MIN_REQ, null, 0.0);
        assertEquals(Verdict.NO_DATA, v.verdict());
    }

    @Test
    void noDataWhenErrorRateIsNull() {
        StepVerdict v = eval(MIN_REQ, 50.0, null);
        assertEquals(Verdict.NO_DATA, v.verdict());
    }

    // ── threshold boundary ───────────────────────────────────────────────────

    @Test
    void exactlyAtMinRequestsIsNotNoData() {
        // MIN_REQ requests is sufficient data
        StepVerdict v = eval(MIN_REQ, 50.0, 0.0);
        assertEquals(Verdict.PASS, v.verdict());
    }

    @Test
    void oneAboveBudgetIsFail() {
        // machine-precision above threshold
        StepVerdict v = eval(100, Math.nextUp(BUDGET_MS), 0.0);
        assertEquals(Verdict.FAIL, v.verdict());
    }

    @Test
    void oneAboveMaxErrorRateIsFail() {
        StepVerdict v = eval(100, 50.0, Math.nextUp(MAX_ERR));
        assertEquals(Verdict.FAIL, v.verdict());
    }

    // ── helper ───────────────────────────────────────────────────────────────

    private static StepVerdict eval(int requests, Double p95, Double errRate) {
        return SloEvaluator.evaluate(requests, p95, errRate, BUDGET_MS, MAX_ERR, MIN_REQ);
    }
}
