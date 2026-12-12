package com.pulseforge.model;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public enum Pattern {
    BASELINE, RAMP_UP, SPIKE;

    public static Pattern fromValue(String value) {
        if (value == null || value.isBlank()) {
            return BASELINE;
        }
        // accept hyphens as well as underscores, case-insensitive
        String normalized = value.trim().toUpperCase().replace('-', '_');
        return switch (normalized) {
            case "BASELINE" -> BASELINE;
            case "RAMP_UP"  -> RAMP_UP;
            case "SPIKE"    -> SPIKE;
            default -> throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Unknown pattern '" + value + "'. Valid values: BASELINE, RAMP_UP, SPIKE"
            );
        };
    }
}
