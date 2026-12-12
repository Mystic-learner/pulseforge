package com.pulseforge.model;

/**
 * One completed HTTP response captured by a virtual user.
 * completedAtMs is milliseconds since the run's worker started.
 */
public record Observation(double latencyMs, int statusCode, boolean success, long completedAtMs) {}
