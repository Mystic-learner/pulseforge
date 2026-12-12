package com.pulseforge.model;

import java.util.List;

public record Finding(
    String id,
    Severity severity,
    String title,
    String statement,
    List<Evidence> evidence
) {
    public enum Severity { INFO, WARNING, CRITICAL }
}
