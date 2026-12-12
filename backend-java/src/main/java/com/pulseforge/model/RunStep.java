package com.pulseforge.model;

import java.time.Instant;

/** One evaluated step in a breaking-point run. */
public record RunStep(
    String runId,
    int stepIndex,
    int users,
    StepVerdict.Verdict verdict,
    String machineReason,
    String humanReason,
    int requests,
    Double p95Ms,
    Double errorRate,
    Instant measuredAt
) {}
