package com.pulseforge.model;

import java.util.List;

public record ReportModel(
    String schemaVersion,
    String ruleSetVersion,
    String generatedAt,
    String runId,
    String runName,
    RunStatus status,
    String verdict,
    boolean partial,
    boolean samplesComplete,
    KeyNumbers keyNumbers,
    List<Finding> findings,
    List<RuleResult> sloRules,
    ErrorBreakdown errorBreakdown,
    StepReport stepReport,
    List<ReportLimit> limits,
    String resolvedUrl  // query-value-redacted; null if not set
) {
    public record KeyNumbers(
        int requests,
        Double successRate,
        Double p50Ms,
        Double p95Ms,
        Double p99Ms,
        Double throughput,
        int errorCount,
        Long actualDurationSeconds
    ) {}

    public record ErrorBreakdown(
        int total,
        int errors4xx,
        int errors5xx,
        int errorsNetwork,
        Integer firstErrorAtSecond,
        Integer usersAtFirstError
    ) {}

    public record StepReport(
        String outcome,
        Integer safeUsers,
        Integer breakUsers,
        List<StepSummary> steps
    ) {}

    public record StepSummary(
        int stepIndex,
        int users,
        String verdict,
        int requests,
        Double p95Ms,
        Double errorRate,
        String machineReason,
        String humanReason
    ) {}

    public record ReportLimit(String id, String text) {}
}
