package com.pulseforge.worker;

import com.pulseforge.model.Metrics;
import com.pulseforge.model.RuleResult;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.model.SloRules;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** Pure static evaluator. No Spring, no I/O. */
public final class RunVerdictEvaluator {
    private RunVerdictEvaluator() {}

    public static RunVerdict evaluate(SloRules slo, Metrics metrics, RunStatus status) {
        return evaluate(slo, metrics, status, false, null);
    }

    public static RunVerdict evaluate(SloRules slo, Metrics metrics, RunStatus status,
                                       boolean adHoc, String profileName) {
        int requests = metrics != null ? metrics.getRequestCount() : 0;
        boolean isFinal = isTerminal(status);

        // 1. No SLO → null verdict
        if (slo == null) {
            return new RunVerdict(null, isFinal, false, false, adHoc, null,
                requests, 0, profileName, List.of());
        }

        // Build per-rule rows (always, for informational value)
        List<RuleResult> rules = new ArrayList<>();
        if (slo.p95Ms() != null)
            rules.add(grade("p95Ms", slo.p95Ms(), metrics != null ? metrics.getP95Ms() : null, "ms", true));
        if (slo.p99Ms() != null)
            rules.add(grade("p99Ms", slo.p99Ms(), metrics != null ? metrics.getP99Ms() : null, "ms", true));
        if (slo.maxErrorRate() != null)
            rules.add(grade("maxErrorRate", slo.maxErrorRate(), metrics != null ? metrics.getErrorRate() : null, "fraction", true));
        if (slo.minThroughput() != null)
            rules.add(grade("minThroughput", slo.minThroughput(), metrics != null ? metrics.getThroughput() : null, "req/s", false));

        // 3. Not enough data
        if (metrics == null || requests < slo.minRequests()) {
            return new RunVerdict("NO_DATA", isFinal, false, false, adHoc,
                "only " + requests + " requests, need " + slo.minRequests(),
                requests, slo.minRequests(), profileName, rules);
        }

        boolean anyFail = rules.stream().anyMatch(r -> "FAIL".equals(r.result()));

        // 4. FAILED / CANCELLED — never PASS
        if (status == RunStatus.FAILED || status == RunStatus.CANCELLED) {
            if (anyFail) {
                return new RunVerdict("FAIL", true, true, false, adHoc, failReason(rules),
                    requests, slo.minRequests(), profileName, rules);
            }
            return new RunVerdict("NO_DATA", true, false, false, adHoc, "run did not complete",
                requests, slo.minRequests(), profileName, rules);
        }

        // 5-6. COMPLETED or live (RUNNING/QUEUED with final=false)
        if (anyFail) {
            return new RunVerdict("FAIL", isFinal, false, false, adHoc, failReason(rules),
                requests, slo.minRequests(), profileName, rules);
        }
        return new RunVerdict("PASS", isFinal, false, false, adHoc, null,
            requests, slo.minRequests(), profileName, rules);
    }

    private static RuleResult grade(String ruleName, double limit, Double measured,
                                     String unit, boolean isMaxType) {
        if (measured == null)
            return new RuleResult(ruleName, limit, null, unit, "NO_DATA", null);
        boolean passes = isMaxType ? measured <= limit : measured >= limit;
        double marginPct = isMaxType
            ? (measured - limit) / limit * 100.0
            : (limit - measured) / limit * 100.0;
        return new RuleResult(ruleName, limit, measured, unit, passes ? "PASS" : "FAIL", marginPct);
    }

    private static String failReason(List<RuleResult> rules) {
        return rules.stream()
            .filter(r -> "FAIL".equals(r.result()))
            .map(r -> String.format(java.util.Locale.ROOT,
                "%s: measured %.3f %s, limit %.3f", r.rule(), r.measured(), r.unit(), r.limit()))
            .collect(Collectors.joining("; "));
    }

    private static boolean isTerminal(RunStatus status) {
        return status == RunStatus.COMPLETED
            || status == RunStatus.FAILED
            || status == RunStatus.CANCELLED;
    }
}
