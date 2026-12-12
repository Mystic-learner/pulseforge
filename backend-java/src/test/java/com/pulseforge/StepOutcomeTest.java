package com.pulseforge;

import com.pulseforge.model.RunStep;
import com.pulseforge.model.StepOutcome;
import com.pulseforge.model.StepOutcome.Outcome;
import com.pulseforge.model.StepPlan;
import com.pulseforge.model.StepVerdict;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StepOutcomeTest {

    // confirmSteps=2 plan used by most tests
    private static final StepPlan PLAN = StepPlan.of(10, 10, 15, 3, 50, 100.0, 0.10, 10, 2, 0, 600);

    @Test
    void breaking_point_found() {
        // P(10), P(20), F(30), F(40) → confirmed at index 3, breakUsers=30, safeUsers=20
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.PASS),
            step(1, 20, StepVerdict.Verdict.PASS),
            step(2, 30, StepVerdict.Verdict.FAIL),
            step(3, 40, StepVerdict.Verdict.FAIL)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, false);
        assertEquals(Outcome.BREAKING_POINT_FOUND, r.outcome());
        assertEquals(20, r.safeUsers());
        assertEquals(30, r.breakUsers());
    }

    @Test
    void fails_at_start() {
        // F(10), F(20) → confirmed at index 1, breakUsers=10, safeUsers=null
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.FAIL),
            step(1, 20, StepVerdict.Verdict.FAIL)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, false);
        assertEquals(Outcome.FAILS_AT_START, r.outcome());
        assertNull(r.safeUsers());
        assertEquals(10, r.breakUsers());
    }

    @Test
    void no_break() {
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.PASS),
            step(1, 20, StepVerdict.Verdict.PASS),
            step(2, 30, StepVerdict.Verdict.PASS)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, false);
        assertEquals(Outcome.NO_BREAK_WITHIN_LIMIT, r.outcome());
        assertNull(r.safeUsers());
        assertNull(r.breakUsers());
    }

    @Test
    void unconfirmed_break() {
        // P(10), F(20) → only 1 fail, confirmSteps=2 → UNCONFIRMED
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.PASS),
            step(1, 20, StepVerdict.Verdict.FAIL)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, false);
        assertEquals(Outcome.UNCONFIRMED_BREAK, r.outcome());
    }

    @Test
    void insufficient_data() {
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.NO_DATA),
            step(1, 20, StepVerdict.Verdict.NO_DATA)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, false);
        assertEquals(Outcome.INSUFFICIENT_DATA, r.outcome());
    }

    @Test
    void cancelled_with_safe_users() {
        // P(10), ND(20) cancelled → CANCELLED, safeUsers=10
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.PASS),
            step(1, 20, StepVerdict.Verdict.NO_DATA)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, true);
        assertEquals(Outcome.CANCELLED, r.outcome());
        assertEquals(10, r.safeUsers());
        assertNull(r.breakUsers());
    }

    @Test
    void recovery_no_break() {
        // P→F→P (confirmSteps=2) → no confirmed break → NO_BREAK_WITHIN_LIMIT
        List<RunStep> steps = List.of(
            step(0, 10, StepVerdict.Verdict.PASS),
            step(1, 20, StepVerdict.Verdict.FAIL),
            step(2, 30, StepVerdict.Verdict.PASS)
        );
        StepOutcome.Result r = StepOutcome.derive(PLAN, steps, false);
        assertEquals(Outcome.NO_BREAK_WITHIN_LIMIT, r.outcome());
    }

    @Test
    void empty_steps_gives_insufficient_data() {
        StepOutcome.Result r = StepOutcome.derive(PLAN, List.of(), false);
        assertEquals(Outcome.INSUFFICIENT_DATA, r.outcome());
    }

    @Test
    void empty_steps_cancelled_gives_cancelled() {
        StepOutcome.Result r = StepOutcome.derive(PLAN, List.of(), true);
        assertEquals(Outcome.CANCELLED, r.outcome());
        assertNull(r.safeUsers());
    }

    // ── helper ────────────────────────────────────────────────────────────────

    private static RunStep step(int index, int users, StepVerdict.Verdict verdict) {
        return new RunStep("run-test", index, users, verdict, null, null, 100, 50.0, 0.01, Instant.now());
    }
}
