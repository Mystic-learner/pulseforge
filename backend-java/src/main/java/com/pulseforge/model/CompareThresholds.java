package com.pulseforge.model;

public record CompareThresholds(
    double latencyPctThreshold,
    double latencyAbsMsThreshold,
    double errorRatePpThreshold,
    int minRequestsPerRun,
    boolean includeThroughput
) {
    public static CompareThresholds defaults() {
        return new CompareThresholds(10.0, 5.0, 0.5, 100, false);
    }
}
