package com.pulseforge.model;

import java.time.Instant;

/** One row in run_samples — one second of a run, written by SampleWriter. */
public record RunSample(
    String  runId,
    int     elapsedSec,
    Instant sampledAt,
    int     activeUsers,
    int     requests,
    int     errors,
    int     errors4xx,
    int     errors5xx,
    int     errorsNetwork,
    Double  avgMs,
    Double  p50Ms,
    Double  p95Ms,
    Double  p99Ms,
    Double  maxMs
) {}
