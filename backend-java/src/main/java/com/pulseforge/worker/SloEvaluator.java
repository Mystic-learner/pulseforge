package com.pulseforge.worker;

import com.pulseforge.model.StepVerdict;
import com.pulseforge.model.StepVerdict.Verdict;

/**
 * Pure, side-effect-free SLO evaluation. No Spring, no I/O.
 * Feature 6 (real SLOs) reuses this class.
 *
 * <p>Thresholds: p95 <= budget and errorRate <= max is PASS.
 * Strictly greater than is FAIL. Equal to the threshold is PASS.</p>
 */
public final class SloEvaluator {
    private SloEvaluator() {}

    /**
     * @param requests    total requests in the measurement window
     * @param p95Ms       p95 latency in ms, or null if not computable
     * @param errorRate   fraction of non-2xx/failed requests, or null
     * @param p95Budget   SLO budget in ms
     * @param maxErrorRate SLO max error fraction (0 < x <= 1)
     * @param minRequests minimum requests for a valid measurement
     */
    public static StepVerdict evaluate(
        int requests,
        Double p95Ms,
        Double errorRate,
        double p95Budget,
        double maxErrorRate,
        int minRequests
    ) {
        if (requests < minRequests || p95Ms == null || errorRate == null) {
            return new StepVerdict(Verdict.NO_DATA, null, null);
        }

        boolean p95Failed  = p95Ms    > p95Budget;
        boolean errFailed  = errorRate > maxErrorRate;

        if (!p95Failed && !errFailed) {
            return new StepVerdict(Verdict.PASS, null, null);
        }

        String machineReason;
        String humanReason;

        if (p95Failed && errFailed) {
            machineReason = "p95_and_error_rate_exceeded";
            humanReason   = String.format(
                java.util.Locale.ROOT,
                "p95 %.3f ms exceeds budget %.3f ms and error rate %.6f exceeds max %.6f",
                p95Ms, p95Budget, errorRate, maxErrorRate
            );
        } else if (p95Failed) {
            machineReason = "p95_exceeded";
            humanReason   = String.format(
                java.util.Locale.ROOT,
                "p95 %.3f ms exceeds budget %.3f ms",
                p95Ms, p95Budget
            );
        } else {
            machineReason = "error_rate_exceeded";
            humanReason   = String.format(
                java.util.Locale.ROOT,
                "error rate %.6f exceeds max %.6f",
                errorRate, maxErrorRate
            );
        }

        return new StepVerdict(Verdict.FAIL, machineReason, humanReason);
    }
}
