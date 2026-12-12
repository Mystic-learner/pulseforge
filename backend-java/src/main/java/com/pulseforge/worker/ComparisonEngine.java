package com.pulseforge.worker;

import com.pulseforge.model.CompareResult;
import com.pulseforge.model.CompareResult.*;
import com.pulseforge.model.CompareThresholds;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.SloRules;
import com.pulseforge.model.StepOutcome;
import com.pulseforge.model.StepPlan;
import com.pulseforge.worker.ComparabilityChecker.CheckResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public final class ComparisonEngine {
    private ComparisonEngine() {}

    public static CompareResult compute(
        Run baseline, Run current,
        List<RunSample> baselineSamples, List<RunSample> currentSamples,
        List<RunStep> baselineSteps, List<RunStep> currentSteps,
        CheckResult check, CompareThresholds thresholds
    ) {
        boolean isStep = baseline.getRequest().getStepPlan() != null;

        List<MetricResult> metrics = new ArrayList<>();

        if (check.isComparable()) {
            metrics.add(buildLatency("p95Ms",    baseline, current, baselineSamples, currentSamples, thresholds, true));
            metrics.add(buildLatency("p99Ms",    baseline, current, baselineSamples, currentSamples, thresholds, true));
            metrics.add(buildLatency("p50Ms",    baseline, current, baselineSamples, currentSamples, thresholds, false));
            metrics.add(buildErrorRate(baseline, current, baselineSamples, currentSamples, thresholds));
            metrics.add(buildThroughput(baseline, current, thresholds));
        }

        // Status + confidence
        String status;
        String confidence;
        if (!check.isComparable()) {
            status     = "INCONCLUSIVE";
            confidence = null;
        } else {
            List<MetricResult> regressionTriggers = metrics.stream()
                .filter(m -> m.countsTowardRegression() && "WORSE".equals(m.direction()) && m.beyondThreshold())
                .collect(Collectors.toList());
            List<MetricResult> improvementTriggers = metrics.stream()
                .filter(m -> m.countsTowardRegression() && "BETTER".equals(m.direction()) && m.beyondThreshold())
                .collect(Collectors.toList());

            if (!regressionTriggers.isEmpty()) {
                status = "REGRESSION";
                confidence = computeConfidence(regressionTriggers, check.warnings().size());
            } else if (!improvementTriggers.isEmpty()) {
                status = "IMPROVEMENT";
                confidence = computeConfidence(improvementTriggers, check.warnings().size());
            } else {
                status     = "NO_CHANGE";
                confidence = null;
            }
        }

        // SLO change
        SloChange sloChange = buildSloChange(baseline, current);

        // Capacity (step runs)
        CapacityResult capacity = null;
        if (isStep && check.isComparable()) {
            capacity = buildCapacity(baseline, current, baselineSteps, currentSteps);
        }

        // Series
        Map<String, List<SeriesPoint>> series = new HashMap<>();
        series.put("baseline", toSeries(baselineSamples));
        series.put("current",  toSeries(currentSamples));

        // Summary
        String summary = buildSummary(status, check, metrics);

        return new CompareResult(
            check.isComparable(),
            check.blockers(),
            check.warnings(),
            status,
            confidence,
            summary,
            metrics,
            sloChange,
            capacity,
            series,
            thresholds,
            ComparisonRules.RULE_SET_VERSION,
            Instant.now().toString()
        );
    }

    // ── metric builders ───────────────────────────────────────────────────────

    private static MetricResult buildLatency(
        String name,
        Run baseline, Run current,
        List<RunSample> bSamples, List<RunSample> cSamples,
        CompareThresholds thresholds,
        boolean countsTowardRegression
    ) {
        Double bVal = getLatency(baseline, name);
        Double cVal = getLatency(current,  name);

        if (bVal == null || cVal == null) {
            return new MetricResult(name, bVal, cVal, null, null, "SAME", false, countsTowardRegression,
                new MetricSupport("probability_of_superiority", null, 0, "LOW"));
        }

        double abs  = cVal - bVal;
        Double pct  = bVal == 0 ? null : (abs / bVal * 100.0);

        String direction;
        if (abs > 0)      direction = "WORSE";
        else if (abs < 0) direction = "BETTER";
        else              direction = "SAME";

        boolean beyond = false;
        if (countsTowardRegression && pct != null) {
            beyond = Math.abs(pct) >= thresholds.latencyPctThreshold()
                  && Math.abs(abs) >= thresholds.latencyAbsMsThreshold();
        }

        MetricSupport support = computePoS(bSamples, cSamples, name, direction);

        return new MetricResult(name, bVal, cVal, abs, pct, direction, beyond, countsTowardRegression, support);
    }

    private static MetricResult buildErrorRate(
        Run baseline, Run current,
        List<RunSample> bSamples, List<RunSample> cSamples,
        CompareThresholds thresholds
    ) {
        Double bFrac = baseline.getMetrics() == null ? null : baseline.getMetrics().getErrorRate();
        Double cFrac = current.getMetrics()  == null ? null : current.getMetrics().getErrorRate();

        if (bFrac == null || cFrac == null) {
            return new MetricResult("errorRate", bFrac, cFrac, null, null, "SAME", false, true,
                new MetricSupport("z_score", null, 0, "LOW"));
        }

        double bPp = bFrac * 100.0;
        double cPp = cFrac * 100.0;
        double abs = cPp - bPp;
        Double pct = bPp == 0 ? null : (abs / bPp * 100.0);

        String direction;
        if (abs > 0)      direction = "WORSE";
        else if (abs < 0) direction = "BETTER";
        else              direction = "SAME";

        boolean beyond = Math.abs(abs) >= thresholds.errorRatePpThreshold();

        MetricSupport support = computeZScore(baseline, current);

        return new MetricResult("errorRate", bPp, cPp, abs, pct, direction, beyond, true, support);
    }

    private static MetricResult buildThroughput(Run baseline, Run current, CompareThresholds thresholds) {
        Double bVal = baseline.getMetrics() == null ? null : baseline.getMetrics().getThroughput();
        Double cVal = current.getMetrics()  == null ? null : current.getMetrics().getThroughput();

        if (bVal == null || cVal == null) {
            return new MetricResult("throughput", bVal, cVal, null, null, "SAME", false,
                thresholds.includeThroughput(),
                new MetricSupport("none", null, 0, "LOW"));
        }

        double abs  = cVal - bVal;
        Double pct  = bVal == 0 ? null : (abs / bVal * 100.0);

        // Lower throughput = WORSE
        String direction;
        if (abs < 0)      direction = "WORSE";
        else if (abs > 0) direction = "BETTER";
        else              direction = "SAME";

        boolean beyond = pct != null && Math.abs(pct) >= thresholds.latencyPctThreshold();

        return new MetricResult("throughput", bVal, cVal, abs, pct, direction, beyond,
            thresholds.includeThroughput(),
            new MetricSupport("none", null, 0, "LOW"));
    }

    // ── probability of superiority ────────────────────────────────────────────

    public static MetricSupport computePoS(
        List<RunSample> bSamples, List<RunSample> cSamples,
        String metricField, String direction
    ) {
        List<Double> b = extractMetric(bSamples, metricField);
        List<Double> c = extractMetric(cSamples, metricField);

        int nb = b.size(), nc = c.size();
        if (nb == 0 || nc == 0) {
            return new MetricSupport("probability_of_superiority", 0.5, 0, "LOW");
        }

        double score = 0;
        for (double bi : b) {
            for (double ci : c) {
                if      (ci > bi) score += 1.0;
                else if (ci == bi) score += 0.5;
            }
        }
        double pos = score / ((double) nb * nc);

        // relevant_pos: how consistent is the direction we observed?
        double relevant = "BETTER".equals(direction) ? (1.0 - pos) : pos;

        String level;
        if (nb >= ComparisonRules.POS_HIGH_MIN_SECONDS
                && nc >= ComparisonRules.POS_HIGH_MIN_SECONDS
                && relevant >= ComparisonRules.POS_HIGH_THRESHOLD) {
            level = "HIGH";
        } else if (nb >= ComparisonRules.POS_MEDIUM_MIN_SECONDS
                && nc >= ComparisonRules.POS_MEDIUM_MIN_SECONDS
                && relevant >= ComparisonRules.POS_MEDIUM_THRESHOLD) {
            level = "MEDIUM";
        } else {
            level = "LOW";
        }

        return new MetricSupport("probability_of_superiority", pos, Math.min(nb, nc), level);
    }

    private static List<Double> extractMetric(List<RunSample> samples, String field) {
        List<Double> result = new ArrayList<>();
        for (RunSample s : samples) {
            if (s.requests() < ComparisonRules.POS_MIN_REQUESTS_PER_SECOND) continue;
            Double val = switch (field) {
                case "p95Ms" -> s.p95Ms();
                case "p99Ms" -> s.p99Ms();
                case "p50Ms" -> s.p50Ms();
                default      -> null;
            };
            if (val != null) result.add(val);
        }
        return result;
    }

    // ── two-proportion z-score ────────────────────────────────────────────────

    public static MetricSupport computeZScore(Run baseline, Run current) {
        if (baseline.getMetrics() == null || current.getMetrics() == null) {
            return new MetricSupport("z_score", 0.0, 0, "LOW");
        }
        int n1 = baseline.getMetrics().getRequestCount();
        int n2 = current.getMetrics().getRequestCount();
        int e1 = baseline.getMetrics().getErrorCount();
        int e2 = current.getMetrics().getErrorCount();

        if (n1 == 0 || n2 == 0) {
            return new MetricSupport("z_score", 0.0, 0, "LOW");
        }

        double p1 = (double) e1 / n1;
        double p2 = (double) e2 / n2;
        double pooled = (double)(e1 + e2) / (n1 + n2);
        double se = Math.sqrt(pooled * (1.0 - pooled) * (1.0 / n1 + 1.0 / n2));
        double z  = se == 0 ? 0.0 : (p2 - p1) / se;

        double absZ = Math.abs(z);
        String level = absZ >= ComparisonRules.Z_HIGH_THRESHOLD ? "HIGH"
                     : absZ >= ComparisonRules.Z_MEDIUM_THRESHOLD ? "MEDIUM"
                     : "LOW";

        return new MetricSupport("z_score", z, Math.min(n1, n2), level);
    }

    // ── confidence ────────────────────────────────────────────────────────────

    private static String computeConfidence(List<MetricResult> triggered, int warningCount) {
        // Weakest level among triggered metrics
        int rank = 0; // HIGH=2, MEDIUM=1, LOW=0
        boolean found = false;
        for (MetricResult m : triggered) {
            if (m.support() == null) continue;
            int r = levelRank(m.support().level());
            if (!found || r < rank) { rank = r; found = true; }
        }
        if (!found) return null;
        // Downgrade one level per warning
        rank = Math.max(0, rank - warningCount);
        return switch (rank) {
            case 2  -> "HIGH";
            case 1  -> "MEDIUM";
            default -> "LOW";
        };
    }

    private static int levelRank(String level) {
        return switch (level == null ? "" : level) {
            case "HIGH"   -> 2;
            case "MEDIUM" -> 1;
            default       -> 0;
        };
    }

    // ── SLO change ────────────────────────────────────────────────────────────

    private static SloChange buildSloChange(Run baseline, Run current) {
        SloRules bSlo = baseline.getSlo();
        SloRules cSlo = current.getSlo();
        if (bSlo == null || cSlo == null) return null;
        if (!sloRulesEqual(bSlo, cSlo)) return null;

        String bVerdict = baseline.getVerdict();
        String cVerdict = current.getVerdict();

        String callout = null;
        if ("PASS".equals(bVerdict) && "FAIL".equals(cVerdict)) {
            callout = "Now breaks the SLO promise.";
        } else if ("FAIL".equals(bVerdict) && "PASS".equals(cVerdict)) {
            callout = "Now meets the SLO promise.";
        }
        return new SloChange(bVerdict, cVerdict, callout);
    }

    private static boolean sloRulesEqual(SloRules a, SloRules b) {
        return nullEq(a.p95Ms(), b.p95Ms())
            && nullEq(a.p99Ms(), b.p99Ms())
            && nullEq(a.maxErrorRate(), b.maxErrorRate())
            && nullEq(a.minThroughput(), b.minThroughput());
    }

    private static boolean nullEq(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.equals(b);
    }

    // ── capacity (step runs) ──────────────────────────────────────────────────

    private static CapacityResult buildCapacity(
        Run baseline, Run current,
        List<RunStep> bSteps, List<RunStep> cSteps
    ) {
        StepPlan bPlan = baseline.getRequest().getStepPlan();
        StepPlan cPlan = current.getRequest().getStepPlan();
        if (bPlan == null || cPlan == null) return new CapacityResult("INCONCLUSIVE", null, null, null, null, null, null, null);

        boolean bCancelled = baseline.getStatus() == RunStatus.CANCELLED;
        boolean cCancelled = current.getStatus()  == RunStatus.CANCELLED;

        StepOutcome.Result bOutcome = bSteps.isEmpty() ? null : StepOutcome.derive(bPlan, bSteps, bCancelled);
        StepOutcome.Result cOutcome = cSteps.isEmpty() ? null : StepOutcome.derive(cPlan, cSteps, cCancelled);

        if (bOutcome == null || cOutcome == null
            || bOutcome.outcome() == StepOutcome.Outcome.INSUFFICIENT_DATA
            || cOutcome.outcome() == StepOutcome.Outcome.INSUFFICIENT_DATA) {
            return new CapacityResult("INCONCLUSIVE", null, null, null, null, null, null, null);
        }

        Integer bSafe  = bOutcome.safeUsers();
        Integer cSafe  = cOutcome.safeUsers();
        Integer bBreak = bOutcome.breakUsers();
        Integer cBreak = cOutcome.breakUsers();

        int stepSize = bPlan.stepUsers();
        String resolution = "±" + stepSize + " users (the step size)";

        Double bPeak = peakThroughput(bSteps, bPlan);
        Double cPeak = peakThroughput(cSteps, cPlan);

        String capStatus;
        if (bSafe != null && cSafe != null) {
            int drop = bSafe - cSafe;
            if (drop >= stepSize && (double) drop / bSafe >= ComparisonRules.CAPACITY_REGRESSION_MIN_DROP_PCT) {
                capStatus = "REGRESSION";
            } else {
                int gain = cSafe - bSafe;
                if (gain >= stepSize && (double) gain / bSafe >= ComparisonRules.CAPACITY_REGRESSION_MIN_DROP_PCT) {
                    capStatus = "IMPROVEMENT";
                } else {
                    capStatus = "NO_CHANGE";
                }
            }
        } else {
            capStatus = "INCONCLUSIVE";
        }

        return new CapacityResult(capStatus, bSafe, cSafe, bBreak, cBreak, bPeak, cPeak, resolution);
    }

    private static Double peakThroughput(List<RunStep> steps, StepPlan plan) {
        double peak = Double.MIN_VALUE;
        boolean found = false;
        for (RunStep step : steps) {
            if (step.requests() > 0) {
                double t = (double) step.requests() / plan.measureSec();
                if (t > peak) { peak = t; found = true; }
            }
        }
        return found ? peak : null;
    }

    // ── series ────────────────────────────────────────────────────────────────

    private static List<SeriesPoint> toSeries(List<RunSample> samples) {
        List<SeriesPoint> pts = new ArrayList<>(samples.size());
        for (RunSample s : samples) {
            pts.add(new SeriesPoint(s.elapsedSec(), s.p95Ms()));
        }
        return pts;
    }

    // ── summary ───────────────────────────────────────────────────────────────

    private static String buildSummary(String status, CheckResult check, List<MetricResult> metrics) {
        return switch (status) {
            case "INCONCLUSIVE" -> "Comparison blocked: " +
                (check.blockers().isEmpty() ? "unknown reason" : check.blockers().get(0));
            case "NO_CHANGE"    -> "All metrics are within the configured thresholds.";
            case "REGRESSION" -> {
                MetricResult m = metrics.stream()
                    .filter(x -> x.countsTowardRegression() && "WORSE".equals(x.direction()) && x.beyondThreshold())
                    .findFirst().orElse(null);
                yield m == null ? "A regression was detected." : summarizeChange(m, true);
            }
            case "IMPROVEMENT" -> {
                MetricResult m = metrics.stream()
                    .filter(x -> x.countsTowardRegression() && "BETTER".equals(x.direction()) && x.beyondThreshold())
                    .findFirst().orElse(null);
                yield m == null ? "An improvement was detected." : summarizeChange(m, false);
            }
            default -> "No change detected.";
        };
    }

    private static String summarizeChange(MetricResult m, boolean isRegression) {
        String verb = isRegression ? "increased" : "decreased";
        if (m.name().startsWith("p")) {
            double absMag = m.absoluteChange() == null ? 0 : Math.abs(m.absoluteChange());
            double pctMag = m.percentChange()  == null ? 0 : Math.abs(m.percentChange());
            String posStr = "";
            if (m.support() != null && m.support().value() != null) {
                int posPct = (int) Math.round(m.support().value() * 100);
                posStr = " and was slower in " + posPct + "% of second-pairs";
            }
            return String.format("%s latency %s by %.0f ms (%.0f%%)%s.",
                m.name(), verb, absMag, pctMag, posStr);
        } else if ("errorRate".equals(m.name())) {
            double absMag = m.absoluteChange() == null ? 0 : Math.abs(m.absoluteChange());
            return String.format("Error rate %s by %.2f pp.", verb, absMag);
        }
        return m.name() + " " + verb + ".";
    }

    // ── utils ─────────────────────────────────────────────────────────────────

    private static Double getLatency(Run run, String name) {
        if (run.getMetrics() == null) return null;
        return switch (name) {
            case "p95Ms" -> run.getMetrics().getP95Ms();
            case "p99Ms" -> run.getMetrics().getP99Ms();
            case "p50Ms" -> run.getMetrics().getP50Ms();
            default      -> null;
        };
    }
}
