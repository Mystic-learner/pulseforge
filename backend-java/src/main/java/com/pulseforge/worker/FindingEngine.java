package com.pulseforge.worker;

import com.pulseforge.model.Evidence;
import com.pulseforge.model.Finding;
import com.pulseforge.model.Finding.Severity;
import com.pulseforge.model.Metrics;
import com.pulseforge.model.RuleResult;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.model.StepOutcome;
import com.pulseforge.model.StepPlan;
import com.pulseforge.model.StepVerdict;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

public final class FindingEngine {
    private FindingEngine() {}

    public static List<Finding> computeFixedLoad(Run run, List<RunSample> samples,
                                                  RunVerdict verdict) {
        List<Finding> findings = new ArrayList<>();
        if (run == null) return findings;

        Metrics m = run.getMetrics();
        if (m == null || m.getRequestCount() <= 0) return findings;

        // 1. all_failed
        if (m.getErrorRate() != null && m.getErrorRate() >= 1.0) {
            findings.add(new Finding("all_failed", Severity.CRITICAL,
                "Every request failed",
                "Every request failed. Check the target before interpreting latency numbers.",
                List.of(
                    ev("Requests", fmt(m.getRequestCount()), "requests"),
                    ev("Errors", fmt(m.getErrorCount()), "errors")
                )));
        }

        // 2. slo_result
        if (verdict != null && verdict.verdict() != null) {
            Severity sev = switch (verdict.verdict()) {
                case "FAIL"    -> Severity.CRITICAL;
                case "NO_DATA" -> Severity.WARNING;
                default        -> Severity.INFO;
            };
            String stmt;
            if ("PASS".equals(verdict.verdict())) {
                stmt = "SLO passed. All " + verdict.rules().size() + " rules met their thresholds.";
            } else if ("FAIL".equals(verdict.verdict())) {
                RuleResult first = verdict.rules().stream()
                    .filter(r -> "FAIL".equals(r.result())).findFirst().orElse(null);
                if (first != null) {
                    stmt = "SLO failed. " + first.rule() + ": measured " + fmt(first.measured())
                        + " " + first.unit() + ", limit " + fmt(first.limit()) + " " + first.unit()
                        + (first.marginPct() != null ? " (" + fmt(first.marginPct()) + "% over)." : ".");
                } else {
                    stmt = "SLO failed. " + (verdict.reason() != null ? verdict.reason() : "");
                }
            } else {
                stmt = "Not enough requests to evaluate the SLO ("
                    + verdict.requests() + " of " + verdict.minRequests() + " required).";
            }
            List<Evidence> evs = verdict.rules().stream()
                .map(r -> ev(r.rule(), r.measured() != null ? fmt(r.measured()) : "—", r.unit()))
                .collect(Collectors.toList());
            findings.add(new Finding("slo_result", sev, "SLO " + verdict.verdict(), stmt, evs));
        }

        // 3. errors_present (only when not all failed)
        if (m.getErrorCount() > 0 && (m.getErrorRate() == null || m.getErrorRate() < 1.0)) {
            double rate = m.getErrorRate() != null ? m.getErrorRate() : 0.0;
            Severity sev = rate >= 0.20 ? Severity.CRITICAL : Severity.WARNING;

            int[] firstError = findFirstError(samples);
            String stmt;
            if (firstError != null) {
                stmt = m.getErrorCount() + " errors in " + m.getRequestCount() + " requests ("
                    + fmt(rate * 100) + "%). First error at second " + firstError[0]
                    + " with " + firstError[1] + " active users.";
            } else {
                stmt = m.getErrorCount() + " errors in " + m.getRequestCount() + " requests ("
                    + fmt(rate * 100) + "%).";
            }

            int sum4xx = samples.stream().mapToInt(RunSample::errors4xx).sum();
            int sum5xx = samples.stream().mapToInt(RunSample::errors5xx).sum();
            int sumNet = samples.stream().mapToInt(RunSample::errorsNetwork).sum();

            List<Evidence> evs = new ArrayList<>();
            evs.add(ev("Errors", fmt(m.getErrorCount()), "errors"));
            if (sum4xx + sum5xx + sumNet > 0) {
                evs.add(ev("4xx errors", fmt(sum4xx), "errors"));
                evs.add(ev("5xx errors", fmt(sum5xx), "errors"));
                evs.add(ev("Network failures", fmt(sumNet), "errors"));
            }
            if (firstError != null) {
                evs.add(ev("First error at second", fmt(firstError[0]), "s"));
                evs.add(ev("Active users at first error", fmt(firstError[1]), "users"));
            }
            findings.add(new Finding("errors_present", sev, "Errors observed", stmt, evs));
        }

        // 4. latency_trend
        Finding trendFinding = computeLatencyTrend(samples);
        if (trendFinding != null) findings.add(trendFinding);

        // 5. tail_latency
        if (m.getRequestCount() >= ReportRules.TAIL_MIN_REQUESTS
            && m.getP99Ms() != null && m.getP50Ms() != null && m.getP50Ms() > 0
            && m.getP99Ms() >= ReportRules.TAIL_RATIO * m.getP50Ms()) {
            double ratio = m.getP99Ms() / m.getP50Ms();
            String stmt = fmt(m.getP99Ms()) + " ms p99 is " + fmt(ratio) + "x the "
                + fmt(m.getP50Ms()) + " ms p50. A small fraction of requests are much slower.";
            findings.add(new Finding("tail_latency", Severity.WARNING, "High tail latency", stmt,
                List.of(
                    ev("p50", fmt(m.getP50Ms()), "ms"),
                    ev("p95", fmt(m.getP95Ms()), "ms"),
                    ev("p99", fmt(m.getP99Ms()), "ms"),
                    ev("p99/p50 ratio", fmt(ratio), "x")
                )));
        }

        // 6. load_sensitivity + throughput_flat (RAMP_UP or SPIKE only)
        String patternStr = run.getRequest() != null ? run.getRequest().getPattern() : null;
        if ("RAMP_UP".equals(patternStr) || "SPIKE".equals(patternStr)) {
            computeLoadFindings(samples, findings);
        }

        // 7. low_sample_size
        if (m.getRequestCount() < ReportRules.LOW_SAMPLE_SIZE_THRESHOLD) {
            findings.add(new Finding("low_sample_size", Severity.INFO,
                "Small sample size",
                "Percentiles are based on only " + m.getRequestCount() + " requests and may not be stable.",
                List.of(ev("Request count", fmt(m.getRequestCount()), "requests"))));
        }

        // 8. incomplete_data
        if (!run.isSamplesComplete()) {
            findings.add(new Finding("incomplete_data", Severity.INFO,
                "Incomplete data",
                "Some per-second samples may be missing. The per-second charts may have gaps.",
                List.of()));
        }

        return findings;
    }

    public static List<Finding> computeStepRun(Run run, List<RunStep> steps,
                                                StepOutcome.Result outcome) {
        List<Finding> findings = new ArrayList<>();
        if (outcome == null) return findings;

        StepPlan plan = run.getRequest() != null ? run.getRequest().getStepPlan() : null;

        switch (outcome.outcome()) {
            case BREAKING_POINT_FOUND -> {
                RunStep breakStep = steps.stream()
                    .filter(s -> s.verdict() == StepVerdict.Verdict.FAIL
                        && outcome.breakUsers() != null && s.users() == outcome.breakUsers())
                    .findFirst().orElse(null);
                String reason = breakStep != null && breakStep.humanReason() != null
                    ? breakStep.humanReason() : "";
                String stmt = "Safe up to " + outcome.safeUsers() + " users. Breaks at "
                    + outcome.breakUsers() + " users"
                    + (reason.isEmpty() ? "." : ": " + reason);
                List<Evidence> evs = new ArrayList<>();
                evs.add(ev("Safe up to", fmt(outcome.safeUsers()), "users"));
                evs.add(ev("Breaks at", fmt(outcome.breakUsers()), "users"));
                if (breakStep != null) {
                    if (breakStep.p95Ms() != null) evs.add(ev("p95 at break", fmt(breakStep.p95Ms()), "ms"));
                    if (breakStep.errorRate() != null) evs.add(ev("Error rate at break", fmt(breakStep.errorRate() * 100), "%"));
                }
                findings.add(new Finding("breaking_point", Severity.CRITICAL, "Breaking point found", stmt, evs));
                latencyGrowthFinding(steps, outcome, findings);
            }
            case FAILS_AT_START -> {
                RunStep failStep = steps.stream()
                    .filter(s -> s.verdict() == StepVerdict.Verdict.FAIL).findFirst().orElse(null);
                String reason = failStep != null && failStep.humanReason() != null
                    ? failStep.humanReason() : "";
                String stmt = "Failed from the first step (" + outcome.breakUsers() + " users)"
                    + (reason.isEmpty() ? "." : ": " + reason);
                List<Evidence> evs = new ArrayList<>();
                evs.add(ev("Break users", fmt(outcome.breakUsers()), "users"));
                if (failStep != null && failStep.p95Ms() != null)
                    evs.add(ev("p95 at first step", fmt(failStep.p95Ms()), "ms"));
                findings.add(new Finding("fails_at_start", Severity.CRITICAL, "Failed from first step", stmt, evs));
                latencyGrowthFinding(steps, outcome, findings);
            }
            case NO_BREAK_WITHIN_LIMIT -> {
                RunStep lastPass = null;
                for (int i = steps.size() - 1; i >= 0; i--) {
                    if (steps.get(i).verdict() == StepVerdict.Verdict.PASS) {
                        lastPass = steps.get(i);
                        break;
                    }
                }
                int maxUsers = lastPass != null ? lastPass.users()
                    : (plan != null ? plan.maxUsers() : 0);
                findings.add(new Finding("no_break", Severity.INFO,
                    "No breaking point found",
                    "No breaking point found within the tested range (up to " + maxUsers + " users).",
                    List.of(ev("Max tested users", fmt(maxUsers), "users"))));
            }
            case UNCONFIRMED_BREAK -> {
                int trailingFails = 0;
                for (int i = steps.size() - 1; i >= 0; i--) {
                    if (steps.get(i).verdict() == StepVerdict.Verdict.FAIL) trailingFails++;
                    else break;
                }
                int confirmSteps = plan != null ? plan.confirmSteps() : 2;
                findings.add(new Finding("unconfirmed_break", Severity.WARNING,
                    "Unconfirmed break",
                    "The run ended before the break could be confirmed. The last " + trailingFails
                        + " step(s) failed but " + confirmSteps + " consecutive failures are needed.",
                    List.of(
                        ev("Trailing failures", fmt(trailingFails), "steps"),
                        ev("Required for confirmation", fmt(confirmSteps), "steps")
                    )));
            }
            case INSUFFICIENT_DATA ->
                findings.add(new Finding("insufficient_data", Severity.WARNING,
                    "Insufficient data",
                    "No step produced enough requests to evaluate the SLO.",
                    List.of()));
            case CANCELLED -> {
                int completed = steps.size();
                int total = plan != null ? plan.stepCount() : completed;
                List<Evidence> evs = new ArrayList<>();
                evs.add(ev("Completed steps", fmt(completed), "steps"));
                evs.add(ev("Total planned steps", fmt(total), "steps"));
                if (outcome.safeUsers() != null)
                    evs.add(ev("Safe up to", fmt(outcome.safeUsers()), "users"));
                findings.add(new Finding("cancelled_step", Severity.INFO,
                    "Run cancelled",
                    "Run was cancelled. " + completed + " of " + total + " steps completed.",
                    evs));
            }
        }

        // throughput_saturation
        if (plan != null && steps.size() >= 3) {
            List<RunStep> validSteps = steps.stream()
                .filter(s -> s.p95Ms() != null && s.requests() > 0)
                .collect(Collectors.toList());
            if (validSteps.size() >= 3) {
                computeThroughputSaturation(validSteps, plan, findings);
            }
        }

        // first_errors
        steps.stream()
            .filter(s -> s.errorRate() != null && s.errorRate() > 0)
            .findFirst()
            .ifPresent(s -> findings.add(new Finding("first_errors", Severity.INFO,
                "First errors",
                "First errors appeared at step " + s.stepIndex() + " (" + s.users() + " users): error rate "
                    + fmt(s.errorRate() * 100) + "%.",
                List.of(
                    ev("Step index", fmt(s.stepIndex()), ""),
                    ev("Users", fmt(s.users()), "users"),
                    ev("Error rate", fmt(s.errorRate() * 100), "%")
                ))));

        return findings;
    }

    // ── private helpers ───────────────────────────────────────────────────────

    private static Finding computeLatencyTrend(List<RunSample> samples) {
        List<RunSample> graded = samples.stream()
            .filter(s -> s.requests() >= ReportRules.TREND_MIN_REQUESTS_PER_SECOND && s.p95Ms() != null)
            .collect(Collectors.toList());
        if (graded.isEmpty()) return null;

        int maxElapsed = samples.stream().mapToInt(RunSample::elapsedSec).max().orElse(0);
        double quarter = (maxElapsed + 1) / 4.0;

        List<Double> firstVals = graded.stream()
            .filter(s -> s.elapsedSec() < quarter)
            .map(RunSample::p95Ms).collect(Collectors.toList());
        List<Double> lastVals = graded.stream()
            .filter(s -> s.elapsedSec() > maxElapsed - quarter)
            .map(RunSample::p95Ms).collect(Collectors.toList());

        if (firstVals.size() < ReportRules.TREND_MIN_SECONDS_PER_END
            || lastVals.size() < ReportRules.TREND_MIN_SECONDS_PER_END) return null;

        double firstMedian = median(firstVals);
        double lastMedian  = median(lastVals);
        if (firstMedian <= 0) return null;

        double rise = (lastMedian - firstMedian) / firstMedian;

        if (rise >= ReportRules.TREND_RISE_THRESHOLD) {
            String pct = fmt(rise * 100);
            return new Finding("latency_trend", Severity.WARNING, "Latency rose over the run",
                "Median per-second p95 rose from " + fmt(firstMedian) + " ms to " + fmt(lastMedian)
                    + " ms (" + pct + "% increase).",
                List.of(
                    ev("First-quarter median p95", fmt(firstMedian), "ms"),
                    ev("Last-quarter median p95", fmt(lastMedian), "ms"),
                    ev("Rise", pct, "%")
                ));
        }
        if (rise <= -ReportRules.TREND_FALL_THRESHOLD) {
            String pct = fmt(-rise * 100);
            return new Finding("latency_trend", Severity.INFO, "Latency improved over the run",
                "Median per-second p95 fell from " + fmt(firstMedian) + " ms to " + fmt(lastMedian)
                    + " ms. This is consistent with warm-up.",
                List.of(
                    ev("First-quarter median p95", fmt(firstMedian), "ms"),
                    ev("Last-quarter median p95", fmt(lastMedian), "ms"),
                    ev("Fall", pct, "%")
                ));
        }
        return null;
    }

    private static void computeLoadFindings(List<RunSample> samples, List<Finding> findings) {
        if (samples.isEmpty()) return;
        int maxUsers = samples.stream().mapToInt(RunSample::activeUsers).max().orElse(0);
        if (maxUsers == 0) return;

        double lowCutoff  = maxUsers * ReportRules.LOAD_LOW_USERS_FRACTION;
        double highCutoff = maxUsers * ReportRules.LOAD_HIGH_USERS_FRACTION;

        List<RunSample> lowGroup = samples.stream()
            .filter(s -> s.activeUsers() <= lowCutoff && s.p95Ms() != null)
            .collect(Collectors.toList());
        List<RunSample> highGroup = samples.stream()
            .filter(s -> s.activeUsers() >= highCutoff && s.p95Ms() != null)
            .collect(Collectors.toList());

        if (lowGroup.size() < ReportRules.LOAD_MIN_SECONDS_PER_GROUP
            || highGroup.size() < ReportRules.LOAD_MIN_SECONDS_PER_GROUP) return;

        double lowMedianP95  = median(lowGroup.stream().map(RunSample::p95Ms).collect(Collectors.toList()));
        double highMedianP95 = median(highGroup.stream().map(RunSample::p95Ms).collect(Collectors.toList()));
        double lowMedianThr  = median(lowGroup.stream().map(s -> (double) s.requests()).collect(Collectors.toList()));
        double highMedianThr = median(highGroup.stream().map(s -> (double) s.requests()).collect(Collectors.toList()));

        if (lowMedianP95 > 0 && highMedianP95 / lowMedianP95 >= ReportRules.LOAD_SENSITIVITY_RATIO) {
            double ratio = highMedianP95 / lowMedianP95;
            findings.add(new Finding("load_sensitivity", Severity.WARNING,
                "p95 latency increased significantly under high load",
                "p95 at ≤" + (int) lowCutoff + " users was " + fmt(lowMedianP95)
                    + " ms; at ≥" + (int) highCutoff + " users it was " + fmt(highMedianP95)
                    + " ms (" + fmt(ratio) + "x increase).",
                List.of(
                    ev("Low-load users (≤" + (int) lowCutoff + ")", fmt(lowMedianP95), "ms p95"),
                    ev("High-load users (≥" + (int) highCutoff + ")", fmt(highMedianP95), "ms p95"),
                    ev("Ratio", fmt(ratio), "x")
                )));
        }

        // throughput_flat (separate check)
        double lowAvgUsers  = lowGroup.stream().mapToInt(RunSample::activeUsers).average().orElse(0);
        double highAvgUsers = highGroup.stream().mapToInt(RunSample::activeUsers).average().orElse(0);
        if (lowAvgUsers > 0 && highAvgUsers / lowAvgUsers >= ReportRules.THROUGHPUT_FLAT_USER_RATIO
            && lowMedianThr > 0) {
            double thrRatio = highMedianThr / lowMedianThr;
            if (thrRatio < ReportRules.THROUGHPUT_FLAT_RATIO) {
                double uRatio = highAvgUsers / lowAvgUsers;
                findings.add(new Finding("throughput_flat", Severity.WARNING,
                    "Throughput did not scale with users",
                    "Users grew from ~" + (int) lowAvgUsers + " to ~" + (int) highAvgUsers
                        + " (" + fmt(uRatio) + "x) but throughput only grew from " + fmt(lowMedianThr)
                        + " to " + fmt(highMedianThr) + " req/s (" + fmt(thrRatio)
                        + "x). This is consistent with saturation.",
                    List.of(
                        ev("Low-load users", fmt((int) lowAvgUsers), "users"),
                        ev("High-load users", fmt((int) highAvgUsers), "users"),
                        ev("Low-load throughput", fmt(lowMedianThr), "req/s"),
                        ev("High-load throughput", fmt(highMedianThr), "req/s"),
                        ev("Throughput ratio", fmt(thrRatio), "x")
                    )));
            }
        }
    }

    private static void latencyGrowthFinding(List<RunStep> steps, StepOutcome.Result outcome,
                                              List<Finding> findings) {
        if (steps.isEmpty()) return;
        RunStep first = steps.get(0);
        RunStep breakStep = steps.stream()
            .filter(s -> s.verdict() == StepVerdict.Verdict.FAIL
                && outcome.breakUsers() != null && s.users() == outcome.breakUsers())
            .findFirst().orElse(null);
        if (breakStep == null || first.p95Ms() == null || breakStep.p95Ms() == null) return;
        if (first.p95Ms() <= 0) return;
        double ratio = breakStep.p95Ms() / first.p95Ms();
        findings.add(new Finding("latency_growth", Severity.INFO, "Latency grew with load",
            "p95 latency grew from " + fmt(first.p95Ms()) + " ms at step 0 to "
                + fmt(breakStep.p95Ms()) + " ms at the break step (" + fmt(ratio) + "x).",
            List.of(
                ev("p95 at step 0", fmt(first.p95Ms()), "ms"),
                ev("p95 at break step", fmt(breakStep.p95Ms()), "ms"),
                ev("Ratio", fmt(ratio), "x")
            )));
    }

    private static void computeThroughputSaturation(List<RunStep> validSteps, StepPlan plan,
                                                      List<Finding> findings) {
        double measureSec = plan.measureSec();
        if (measureSec <= 0) return;

        // Find peak throughput
        double peakThr = Double.NEGATIVE_INFINITY;
        int peakUsers = 0;
        for (RunStep s : validSteps) {
            double thr = s.requests() / measureSec;
            if (thr > peakThr) { peakThr = thr; peakUsers = s.users(); }
        }

        // Find saturation point: throughput grew < 5% while p95 grew > 10%
        int satUsers = -1;
        double satThr = 0, satP95 = 0;
        for (int i = 1; i < validSteps.size(); i++) {
            RunStep prev = validSteps.get(i - 1);
            RunStep curr = validSteps.get(i);
            double prevThr = prev.requests() / measureSec;
            double currThr = curr.requests() / measureSec;
            if (prevThr <= 0 || prev.p95Ms() == null || prev.p95Ms() <= 0) continue;
            double thrGrowth = (currThr - prevThr) / prevThr;
            double p95Growth = (curr.p95Ms() - prev.p95Ms()) / prev.p95Ms();
            if (thrGrowth < 0.05 && p95Growth > 0.10) {
                satUsers = curr.users();
                satThr   = currThr;
                satP95   = curr.p95Ms();
                break;
            }
        }

        if (satUsers > 0 && peakThr > Double.NEGATIVE_INFINITY) {
            findings.add(new Finding("throughput_saturation", Severity.INFO,
                "Throughput saturation detected",
                "Peak throughput was " + fmt(peakThr) + " req/s at " + peakUsers
                    + " users. Throughput plateaued at " + satUsers
                    + " users while latency continued rising.",
                List.of(
                    ev("Peak throughput", fmt(peakThr), "req/s"),
                    ev("Peak throughput users", fmt(peakUsers), "users"),
                    ev("Saturation users", fmt(satUsers), "users"),
                    ev("Throughput at saturation", fmt(satThr), "req/s"),
                    ev("p95 at saturation", fmt(satP95), "ms")
                )));
        }
    }

    private static int[] findFirstError(List<RunSample> samples) {
        return samples.stream()
            .filter(s -> s.errors() > 0)
            .findFirst()
            .map(s -> new int[]{s.elapsedSec(), s.activeUsers()})
            .orElse(null);
    }

    static double median(List<Double> values) {
        if (values.isEmpty()) return 0.0;
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        if (n % 2 == 0) return (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
        return sorted.get(n / 2);
    }

    private static Evidence ev(String label, String value, String unit) {
        return new Evidence(label, value, unit);
    }

    private static String fmt(Double v) {
        if (v == null || Double.isNaN(v) || Double.isInfinite(v)) return "—";
        if (v == Math.floor(v) && v < 1e9) return String.format(Locale.ROOT, "%.0f", v);
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static String fmt(int v) { return String.valueOf(v); }
}
