package com.pulseforge.model;

/**
 * One second of observed data, published over SSE and stored via SampleWriter.
 * Null latency/max fields mean no requests completed in this second — never 0.
 * errors4xx/5xx/network are stored in run_samples for feature-7 evidence.
 */
public record Sample(
    int second,
    int activeUsers,
    int requests,
    int errors,
    int errors4xx,
    int errors5xx,
    int errorsNetwork,
    double throughput,
    Double p50,
    Double p95,
    Double p99,
    Double avg,
    Double max,
    Cumulative cumulative
) {
    public record Cumulative(
        long totalRequests,
        long totalErrors,
        double errorRate,
        Double p50,
        Double p95,
        Double p99,
        Double avg
    ) {}
}
