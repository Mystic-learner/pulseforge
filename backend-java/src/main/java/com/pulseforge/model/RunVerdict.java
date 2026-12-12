package com.pulseforge.model;

import java.util.List;

/**
 * Verdict for a single run against its SLO.
 * Stored in verdict_json (without timeline, which is computed on read).
 * verdict is null when no SLO is attached.
 */
public record RunVerdict(
    String verdict,         // "PASS", "FAIL", "NO_DATA", or null
    boolean finalVerdict,   // false while run is RUNNING/QUEUED
    boolean partial,        // FAIL on CANCELLED or FAILED run
    boolean computedOnRead, // true when recomputed from stored metrics (crash/legacy case)
    boolean adHoc,          // true for what-if responses (never stored)
    String reason,
    int requests,
    int minRequests,
    String profileName,
    List<RuleResult> rules
) {}
