package com.pulseforge.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseforge.model.Finding;
import com.pulseforge.model.Metrics;
import com.pulseforge.model.ReportModel;
import com.pulseforge.model.ReportModel.ErrorBreakdown;
import com.pulseforge.model.ReportModel.KeyNumbers;
import com.pulseforge.model.ReportModel.ReportLimit;
import com.pulseforge.model.ReportModel.StepReport;
import com.pulseforge.model.ReportModel.StepSummary;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.model.StepOutcome;
import com.pulseforge.model.StepPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Component
public class ReportAssembler {
    private static final Logger log = LoggerFactory.getLogger(ReportAssembler.class);
    private static final Pattern QUERY_PARAM = Pattern.compile("([?&]\\w[^=&]*)=([^&]*)");

    private final ObjectMapper objectMapper;

    public ReportAssembler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public ReportModel assemble(Run run, List<RunSample> samples, List<RunStep> steps) {
        boolean isStepRun = run.getRequest() != null && run.getRequest().getStepPlan() != null;
        boolean isCancelled = run.getStatus() == RunStatus.CANCELLED;
        boolean isFailed    = run.getStatus() == RunStatus.FAILED;
        boolean partial     = isCancelled || isFailed;

        // 1. Resolve verdict
        RunVerdict verdict = resolveVerdict(run);

        // 2. Key numbers
        Metrics m = run.getMetrics() != null ? run.getMetrics() : new Metrics();
        Double successRate = m.getErrorRate() != null ? 1.0 - m.getErrorRate() : null;
        Long durationSeconds = null;
        if (run.getStartedAt() != null && run.getFinishedAt() != null) {
            durationSeconds = ChronoUnit.SECONDS.between(run.getStartedAt(), run.getFinishedAt());
        }
        KeyNumbers keyNumbers = new KeyNumbers(
            m.getRequestCount(), successRate,
            m.getP50Ms(), m.getP95Ms(), m.getP99Ms(),
            m.getThroughput(), m.getErrorCount(), durationSeconds
        );

        // 3. Error breakdown
        int sum4xx = samples.stream().mapToInt(RunSample::errors4xx).sum();
        int sum5xx = samples.stream().mapToInt(RunSample::errors5xx).sum();
        int sumNet = samples.stream().mapToInt(RunSample::errorsNetwork).sum();
        Integer firstErrorSec = null, usersAtFirstError = null;
        for (RunSample s : samples) {
            if (s.errors() > 0) { firstErrorSec = s.elapsedSec(); usersAtFirstError = s.activeUsers(); break; }
        }
        ErrorBreakdown errorBreakdown = new ErrorBreakdown(
            m.getErrorCount(), sum4xx, sum5xx, sumNet, firstErrorSec, usersAtFirstError);

        // 4. Step report
        StepReport stepReport = null;
        StepOutcome.Result outcomeResult = null;
        if (isStepRun) {
            StepPlan plan = run.getRequest().getStepPlan();
            if (plan != null) {
                outcomeResult = StepOutcome.derive(plan, steps, isCancelled);
                List<StepSummary> summaries = steps.stream().map(s -> new StepSummary(
                    s.stepIndex(), s.users(), s.verdict().name(), s.requests(),
                    s.p95Ms(), s.errorRate(), s.machineReason(), s.humanReason()
                )).collect(Collectors.toList());
                stepReport = new StepReport(
                    outcomeResult.outcome().name(),
                    outcomeResult.safeUsers(),
                    outcomeResult.breakUsers(),
                    summaries
                );
            }
        }

        // 5. Findings
        List<Finding> findings;
        if (isStepRun) {
            findings = FindingEngine.computeStepRun(run, steps, outcomeResult);
        } else {
            findings = FindingEngine.computeFixedLoad(run, samples, verdict);
        }

        // 6. SLO rules
        List<com.pulseforge.model.RuleResult> sloRules =
            verdict != null ? verdict.rules() : null;

        // 7. Limits
        List<ReportLimit> limits = buildLimits(run, samples, isStepRun, partial);

        // 8. Redact URL
        String resolvedUrl = redactUrl(run.getResolvedUrl());

        String verdictStr = verdict != null ? verdict.verdict() : run.getVerdict();

        return new ReportModel(
            "1",
            ReportRules.RULE_SET_VERSION,
            Instant.now().toString(),
            run.getId(),
            run.getRequest() != null ? run.getRequest().getName() : run.getId(),
            run.getStatus(),
            verdictStr,
            partial,
            run.isSamplesComplete(),
            keyNumbers,
            findings,
            sloRules,
            errorBreakdown,
            stepReport,
            limits,
            resolvedUrl
        );
    }

    private RunVerdict resolveVerdict(Run run) {
        String json = run.getVerdictJson();
        if (json != null && !json.isBlank()) {
            try { return objectMapper.readValue(json, RunVerdict.class); } catch (Exception ignored) {}
        }
        if (run.getSlo() != null) {
            return RunVerdictEvaluator.evaluate(run.getSlo(), run.getMetrics(), run.getStatus(),
                false, run.getSloProfileName());
        }
        return null;
    }

    private static List<ReportLimit> buildLimits(Run run, List<RunSample> samples,
                                                   boolean isStepRun, boolean partial) {
        List<ReportLimit> limits = new ArrayList<>();
        limits.add(new ReportLimit("closed_loop",
            "This is a closed-loop load test: each virtual user waits for a response before sending "
            + "the next request. When the target slows down, the request rate falls, so peak throughput "
            + "is a result, not a setting."));
        limits.add(new ReportLimit("single_machine",
            "Load was generated from one machine against one endpoint. The load generator's own CPU "
            + "and network are not measured."));
        if (!samples.isEmpty()) {
            limits.add(new ReportLimit("window_percentiles",
                "Per-second p95 values are window percentiles. They cannot be combined into a "
                + "whole-run percentile; whole-run numbers come from the entire run."));
        }
        if (!isStepRun) {
            limits.add(new ReportLimit("no_warmup_exclusion",
                "Fixed-load runs do not exclude a warm-up period from the whole-run percentiles."));
        }
        if (!run.isSamplesComplete() || partial) {
            limits.add(new ReportLimit("incomplete",
                "Samples were incomplete or the run did not finish normally. Per-second charts may have gaps."));
        }
        return limits;
    }

    static String redactUrl(String url) {
        if (url == null) return null;
        return QUERY_PARAM.matcher(url).replaceAll("$1=•••");
    }
}
