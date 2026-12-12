package com.pulseforge.model;

/**
 * One second of observed data, published over SSE and stored in SampleBuffer.
 * Null latency fields mean no requests completed in this second — never 0.
 */
public record Sample(
    int second,
    int activeUsers,
    int requests,
    int errors,
    double throughput,
    Double p50,
    Double p95,
    Double p99,
    Double avg,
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
