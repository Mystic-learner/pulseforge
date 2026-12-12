package com.pulseforge.worker;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class HeaderMasker {
    private HeaderMasker() {}

    private static final Set<String> FORBIDDEN = Set.of("host", "content-length", "connection");
    private static final Set<String> SENSITIVE_EXACT = Set.of("authorization", "cookie", "x-api-key");
    private static final String MASK = "••••••";

    public static boolean isForbidden(String name) {
        return name != null && FORBIDDEN.contains(name.toLowerCase());
    }

    public static boolean isSensitive(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        return SENSITIVE_EXACT.contains(lower)
            || lower.contains("token")
            || lower.contains("secret");
    }

    /** Returns a copy of the map with sensitive values replaced by MASK. */
    public static Map<String, String> mask(Map<String, String> headers) {
        if (headers == null) return new LinkedHashMap<>();
        Map<String, String> masked = new LinkedHashMap<>(headers.size());
        headers.forEach((name, value) -> masked.put(name, isSensitive(name) ? MASK : value));
        return masked;
    }
}
