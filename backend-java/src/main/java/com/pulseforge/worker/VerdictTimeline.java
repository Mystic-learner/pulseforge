package com.pulseforge.worker;

import com.pulseforge.model.RunSample;
import com.pulseforge.model.SloRules;

import java.util.List;

/** Computes per-second breach information. Informational only — never changes the verdict. */
public final class VerdictTimeline {
    private VerdictTimeline() {}

    public record TimelineResult(
        int gradedSeconds,
        int breachingSeconds,
        double breachingPct,
        Integer firstBreachSecond,
        int longestStreakSeconds,
        int noDataSeconds,
        String note
    ) {}

    private static final String NOTE =
        "per-second grading is information only and does not change the verdict";

    /**
     * Returns null when there are no samples or when the SLO has no latency/error-rate rule
     * (throughput is a whole-run metric, not per-second).
     */
    public static TimelineResult compute(SloRules slo, List<RunSample> samples) {
        if (slo == null || samples == null || samples.isEmpty()) return null;
        boolean hasLatency = slo.p95Ms() != null || slo.p99Ms() != null;
        boolean hasError   = slo.maxErrorRate() != null;
        if (!hasLatency && !hasError) return null;

        int graded = 0, breaching = 0, noData = 0;
        Integer firstBreach = null;
        int currentStreak = 0, longestStreak = 0;

        for (RunSample s : samples) {
            graded++;
            boolean noLatData = s.p95Ms() == null && s.p99Ms() == null;
            if (noLatData && !hasError) {
                noData++;
                currentStreak = 0;
                continue;
            }
            boolean breach = false;
            if (slo.p95Ms() != null && s.p95Ms() != null && s.p95Ms() > slo.p95Ms()) breach = true;
            if (slo.p99Ms() != null && s.p99Ms() != null && s.p99Ms() > slo.p99Ms()) breach = true;
            if (hasError && s.requests() > 0) {
                double errRate = (double) s.errors() / s.requests();
                if (errRate > slo.maxErrorRate()) breach = true;
            }
            if (noLatData && hasError && s.requests() == 0) {
                noData++;
                currentStreak = 0;
                continue;
            }
            if (breach) {
                breaching++;
                currentStreak++;
                if (currentStreak > longestStreak) longestStreak = currentStreak;
                if (firstBreach == null) firstBreach = s.elapsedSec();
            } else {
                currentStreak = 0;
            }
        }

        double pct = graded > 0 ? (double) breaching / graded * 100.0 : 0.0;
        return new TimelineResult(graded, breaching, pct, firstBreach, longestStreak, noData, NOTE);
    }
}
