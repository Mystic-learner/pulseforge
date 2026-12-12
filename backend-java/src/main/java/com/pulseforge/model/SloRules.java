package com.pulseforge.model;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Immutable SLO thresholds snapshot stored with a run. At least one of
 * p95Ms / p99Ms / maxErrorRate / minThroughput must be non-null.
 * Values must pass on equality (measured == limit is PASS, not FAIL).
 */
public record SloRules(
    Double p95Ms,
    Double p99Ms,
    Double maxErrorRate,
    Double minThroughput,
    int minRequests
) {
    public static SloRules of(Double p95Ms, Double p99Ms, Double maxErrorRate,
                               Double minThroughput, int minRequests) {
        if (p95Ms == null && p99Ms == null && maxErrorRate == null && minThroughput == null)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "slo: at least one of p95Ms, p99Ms, maxErrorRate, minThroughput is required");
        if (p95Ms != null && p95Ms <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "slo.p95Ms: must be > 0");
        if (p99Ms != null && p99Ms <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "slo.p99Ms: must be > 0");
        if (p95Ms != null && p99Ms != null && p99Ms < p95Ms)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "slo.p99Ms: must be >= p95Ms when both are set");
        if (maxErrorRate != null && (maxErrorRate <= 0 || maxErrorRate > 1))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "slo.maxErrorRate: must be > 0 and <= 1 (use fraction, e.g. 0.05 for 5%)");
        if (minThroughput != null && minThroughput <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "slo.minThroughput: must be > 0");
        if (minRequests < 10 || minRequests > 10_000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "slo.minRequests: must be between 10 and 10000");
        return new SloRules(p95Ms, p99Ms, maxErrorRate, minThroughput, minRequests);
    }

    public boolean hasAnyRule() {
        return p95Ms != null || p99Ms != null || maxErrorRate != null || minThroughput != null;
    }
}
