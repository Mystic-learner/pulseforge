package com.pulseforge;

import com.pulseforge.model.StepPlan;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class StepPlanTest {

    private static final int MAX_DURATION = 600;

    // ── valid plan ────────────────────────────────────────────────────────────

    @Test
    void validPlanConstructsSuccessfully() {
        StepPlan p = valid();
        assertEquals(10,    p.startUsers());
        assertEquals(10,    p.stepUsers());
        assertEquals(15,    p.stepDurationSec());
        assertEquals(3,     p.warmupSec());
        assertEquals(100,   p.maxUsers());
        assertEquals(120.0, p.sloP95Ms());
        assertEquals(0.05,  p.sloMaxErrorRate());
        assertEquals(50,    p.minRequestsPerStep());
        assertEquals(2,     p.confirmSteps());
        assertEquals(0,     p.thinkTimeMs());
    }

    // ── field validations ─────────────────────────────────────────────────────

    @Test
    void startUsersZeroFails() {
        assertField("startUsers", () -> make(0, 10, 15, 3, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void stepUsersZeroFails() {
        assertField("stepUsers", () -> make(10, 0, 15, 3, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void stepDurationTooShortFails() {
        assertField("stepDurationSec", () -> make(10, 10, 4, 1, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void stepDurationTooLongFails() {
        assertField("stepDurationSec", () -> make(10, 10, 121, 3, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void warmupLeavesLessThanTwoSecondsFails() {
        // stepDuration=10, warmup=9 → measure=1 < 2
        assertField("warmupSec", () -> make(10, 10, 10, 9, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void warmupLeavesTwoSecondsIsValid() {
        // stepDuration=10, warmup=8 → measure=2, OK
        assertDoesNotThrow(() -> make(10, 10, 10, 8, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void negativWarmupFails() {
        assertField("warmupSec", () -> make(10, 10, 15, -1, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void maxUsersExceeds500Fails() {
        assertField("maxUsers", () -> make(10, 10, 15, 3, 501, 120, 0.05, 50, 2, 0));
    }

    @Test
    void maxUsersAt500IsValid() {
        // startUsers=10, stepUsers=15, maxUsers=500 → ceil((500-10)/15)+1 = 34 steps
        // 34 × 15 = 510 s ≤ 600 s → valid
        assertDoesNotThrow(() -> make(10, 15, 15, 3, 500, 120, 0.05, 50, 2, 0));
    }

    @Test
    void startUsersAboveMaxUsersFails() {
        assertField("startUsers", () -> make(110, 10, 15, 3, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void sloP95ZeroFails() {
        assertField("slo.p95Ms", () -> make(10, 10, 15, 3, 100, 0, 0.05, 50, 2, 0));
    }

    @Test
    void sloP95NegativeFails() {
        assertField("slo.p95Ms", () -> make(10, 10, 15, 3, 100, -1, 0.05, 50, 2, 0));
    }

    @Test
    void sloMaxErrorRateZeroFails() {
        assertField("slo.maxErrorRate", () -> make(10, 10, 15, 3, 100, 120, 0, 50, 2, 0));
    }

    @Test
    void sloMaxErrorRateAboveOneFails() {
        assertField("slo.maxErrorRate", () -> make(10, 10, 15, 3, 100, 120, 1.01, 50, 2, 0));
    }

    @Test
    void sloMaxErrorRateAtOneIsValid() {
        assertDoesNotThrow(() -> make(10, 10, 15, 3, 100, 120, 1.0, 50, 2, 0));
    }

    @Test
    void minRequestsBelowTenFails() {
        assertField("minRequestsPerStep", () -> make(10, 10, 15, 3, 100, 120, 0.05, 9, 2, 0));
    }

    @Test
    void confirmStepsZeroFails() {
        assertField("confirmSteps", () -> make(10, 10, 15, 3, 100, 120, 0.05, 50, 0, 0));
    }

    @Test
    void confirmStepsFourFails() {
        assertField("confirmSteps", () -> make(10, 10, 15, 3, 100, 120, 0.05, 50, 4, 0));
    }

    @Test
    void thinkTimeTooHighFails() {
        assertField("thinkTimeMs", () -> make(10, 10, 15, 3, 100, 120, 0.05, 50, 2, 5001));
    }

    // ── 600 s cap ─────────────────────────────────────────────────────────────

    @Test
    void planExceeding600sFails() {
        // startUsers=10, stepUsers=10, maxUsers=100 → 10 steps
        // stepDuration=61 → 10 × 61 = 610 > 600
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> make(10, 10, 61, 3, 100, 120, 0.05, 50, 2, 0));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("plan"), "message should contain 'plan'");
        assertTrue(ex.getMessage().contains("600"),  "message should mention the limit");
    }

    @Test
    void planExactlyAt600sIsValid() {
        // startUsers=10, stepUsers=10, maxUsers=100 → 10 steps, stepDuration=60 → 600 s
        assertDoesNotThrow(() -> make(10, 10, 60, 3, 100, 120, 0.05, 50, 2, 0));
    }

    @Test
    void singleStepPlanAlwaysFitsWithin600s() {
        // startUsers=100, maxUsers=100 → 1 step
        assertDoesNotThrow(() -> make(100, 10, 120, 3, 100, 120, 0.05, 50, 2, 0));
    }

    // ── derived computations ──────────────────────────────────────────────────

    @Test
    void stepCountIsCorrect() {
        // 10, 20, 30, … 100 → 10 steps
        assertEquals(10, valid().stepCount());

        // start == max → 1 step
        StepPlan single = make(100, 10, 15, 3, 100, 120, 0.05, 50, 2, 0);
        assertEquals(1, single.stepCount());

        // start=10, step=30, max=100 → 10, 40, 70, 100 → 4 steps
        StepPlan wide = make(10, 30, 15, 3, 100, 120, 0.05, 50, 2, 0);
        assertEquals(4, wide.stepCount());
    }

    @Test
    void usersAtStepIsCorrect() {
        StepPlan p = valid();
        assertEquals(10,  p.usersAtStep(0));
        assertEquals(20,  p.usersAtStep(1));
        assertEquals(100, p.usersAtStep(9));
        assertEquals(100, p.usersAtStep(99)); // capped at maxUsers
    }

    @Test
    void measureSecIsStepDurationMinusWarmup() {
        assertEquals(12, valid().measureSec()); // 15 - 3
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static StepPlan valid() {
        return make(10, 10, 15, 3, 100, 120, 0.05, 50, 2, 0);
    }

    private static StepPlan make(
        int startUsers, int stepUsers, int stepDurationSec, int warmupSec,
        int maxUsers, double sloP95Ms, double sloMaxErrorRate,
        int minRequestsPerStep, int confirmSteps, int thinkTimeMs
    ) {
        return StepPlan.of(startUsers, stepUsers, stepDurationSec, warmupSec,
                           maxUsers, sloP95Ms, sloMaxErrorRate,
                           minRequestsPerStep, confirmSteps, thinkTimeMs,
                           MAX_DURATION);
    }

    private static void assertField(String expectedField, ThrowingRunnable block) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, block::run);
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertTrue(ex.getMessage().contains(expectedField),
            "Expected message to contain '" + expectedField + "' but got: " + ex.getMessage());
    }

    @FunctionalInterface
    interface ThrowingRunnable { void run(); }
}
