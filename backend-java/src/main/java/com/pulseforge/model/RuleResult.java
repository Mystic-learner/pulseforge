package com.pulseforge.model;

/**
 * Per-rule verdict row in a {@link RunVerdict}.
 * marginPct: positive = beyond the limit (bad), negative = headroom (good).
 * For max-type rules (p95, p99, errorRate): marginPct = (measured - limit) / limit * 100.
 * For min-type rules (throughput):          marginPct = (limit - measured) / limit * 100.
 */
public record RuleResult(
    String rule,
    double limit,
    Double measured,
    String unit,
    String result,     // "PASS", "FAIL", "NO_DATA"
    Double marginPct
) {}
