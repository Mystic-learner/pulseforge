package com.pulseforge.model;

import java.util.List;
import java.util.Map;

public record CompareResult(
    boolean comparable,
    List<String> blockers,
    List<String> warnings,
    String status,
    String confidence,
    String summary,
    List<MetricResult> metrics,
    SloChange sloChange,
    CapacityResult capacity,
    Map<String, List<SeriesPoint>> series,
    CompareThresholds thresholds,
    String ruleSetVersion,
    String generatedAt
) {
    public record MetricResult(
        String name,
        Double baseline,
        Double current,
        Double absoluteChange,
        Double percentChange,
        String direction,
        boolean beyondThreshold,
        boolean countsTowardRegression,
        MetricSupport support
    ) {}

    public record MetricSupport(
        String method,
        Double value,
        int n,
        String level
    ) {}

    public record SloChange(
        String baseline,
        String current,
        String callout
    ) {}

    public record CapacityResult(
        String status,
        Integer baselineSafe,
        Integer currentSafe,
        Integer baselineBreak,
        Integer currentBreak,
        Double baselinePeakThroughput,
        Double currentPeakThroughput,
        String resolution
    ) {}

    public record SeriesPoint(int second, Double p95Ms) {}
}
