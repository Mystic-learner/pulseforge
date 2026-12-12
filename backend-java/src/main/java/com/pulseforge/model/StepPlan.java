package com.pulseforge.model;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Validated breaking-point plan. All fields are immutable after construction.
 * Use {@link #of} to create an instance; the compact constructor is for
 * Jackson deserialization only and must be followed by a call to
 * {@link #validate(StepPlan, int)} before the plan is used.
 */
public record StepPlan(
    int startUsers,
    int stepUsers,
    int stepDurationSec,
    int warmupSec,
    int maxUsers,
    double sloP95Ms,
    double sloMaxErrorRate,
    int minRequestsPerStep,
    int confirmSteps,
    int thinkTimeMs
) {
    /** Defaults matching the spec. */
    public static StepPlan defaults() {
        return new StepPlan(10, 10, 15, 3, 100, -1, -1, 50, 2, 0);
    }

    /**
     * Factory that validates and returns a StepPlan, or throws
     * {@code ResponseStatusException(400)} with the offending field name.
     *
     * @param maxDurationSeconds  the global limit from application.properties
     */
    public static StepPlan of(
        int startUsers, int stepUsers, int stepDurationSec, int warmupSec,
        int maxUsers, double sloP95Ms, double sloMaxErrorRate,
        int minRequestsPerStep, int confirmSteps, int thinkTimeMs,
        int maxDurationSeconds
    ) {
        StepPlan p = new StepPlan(startUsers, stepUsers, stepDurationSec, warmupSec,
                                  maxUsers, sloP95Ms, sloMaxErrorRate,
                                  minRequestsPerStep, confirmSteps, thinkTimeMs);
        validate(p, maxDurationSeconds);
        return p;
    }

    /** Validates an already-constructed plan. Throws 400 on the first violation. */
    public static void validate(StepPlan p, int maxDurationSeconds) {
        require("startUsers",            p.startUsers >= 1,                            "must be >= 1");
        require("stepUsers",             p.stepUsers >= 1,                             "must be >= 1");
        require("stepDurationSec",       p.stepDurationSec >= 5 && p.stepDurationSec <= 120, "must be between 5 and 120");
        require("warmupSec",             p.warmupSec >= 0,                             "must be >= 0");
        require("warmupSec",             p.stepDurationSec - p.warmupSec >= 2,         "stepDurationSec - warmupSec must be >= 2");
        require("maxUsers",              p.maxUsers >= 1,                              "must be >= 1");
        require("maxUsers",              p.maxUsers <= 500,                            "must be <= 500");
        require("startUsers",            p.startUsers <= p.maxUsers,                  "must be <= maxUsers");
        require("slo.p95Ms",             p.sloP95Ms > 0,                              "must be > 0");
        require("slo.maxErrorRate",      p.sloMaxErrorRate > 0 && p.sloMaxErrorRate <= 1, "must be > 0 and <= 1");
        require("minRequestsPerStep",    p.minRequestsPerStep >= 10,                  "must be >= 10");
        require("confirmSteps",          p.confirmSteps >= 1 && p.confirmSteps <= 3,  "must be between 1 and 3");
        require("thinkTimeMs",           p.thinkTimeMs >= 0 && p.thinkTimeMs <= 5000, "must be between 0 and 5000");

        // Worst-case total duration cap
        long worst = (long) p.stepCount() * p.stepDurationSec;
        if (worst > maxDurationSeconds) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "plan: worst-case total " + worst + " s exceeds max-duration-seconds " + maxDurationSeconds
                + ". Reduce maxUsers, stepDurationSec, or increase stepUsers.");
        }
    }

    // ── derived ───────────────────────────────────────────────────────────────

    /** Number of steps from startUsers up to maxUsers (inclusive). */
    public int stepCount() {
        if (startUsers >= maxUsers) return 1;
        return 1 + (maxUsers - startUsers + stepUsers - 1) / stepUsers;
    }

    /** Users active during step i (0-indexed). Never exceeds maxUsers. */
    public int usersAtStep(int stepIndex) {
        return Math.min(startUsers + stepIndex * stepUsers, maxUsers);
    }

    /** Measurement window in seconds (excludes warmup). */
    public int measureSec() {
        return stepDurationSec - warmupSec;
    }

    // ── internals ─────────────────────────────────────────────────────────────

    private static void require(String field, boolean ok, String reason) {
        if (!ok) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + ": " + reason);
    }
}
