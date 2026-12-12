package com.pulseforge.model;

/**
 * Result of evaluating one breaking-point step against the SLO.
 * machineReason and humanReason are null for PASS and NO_DATA.
 */
public record StepVerdict(
    Verdict verdict,
    String machineReason,
    String humanReason
) {
    public enum Verdict { PASS, FAIL, NO_DATA }

    public boolean isFail()   { return verdict == Verdict.FAIL; }
    public boolean isPass()   { return verdict == Verdict.PASS; }
    public boolean isNoData() { return verdict == Verdict.NO_DATA; }
}
