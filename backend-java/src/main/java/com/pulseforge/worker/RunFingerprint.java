package com.pulseforge.worker;

import com.pulseforge.model.Run;
import com.pulseforge.model.StepPlan;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;

public final class RunFingerprint {
    private RunFingerprint() {}

    public static String compute(Run run) {
        try {
            var req = run.getRequest();

            String method = req.getMethod() == null ? "" : req.getMethod().toUpperCase().trim();

            String rawUrl = req.getUrl() == null ? "" : req.getUrl();
            String path = "";
            String sortedQuery = "";
            try {
                URI uri = new URI(rawUrl);
                path = uri.getPath() == null ? "" : uri.getPath();
                String query = uri.getRawQuery();
                if (query != null && !query.isBlank()) {
                    TreeMap<String, String> params = new TreeMap<>();
                    for (String pair : query.split("&")) {
                        int eq = pair.indexOf('=');
                        if (eq >= 0) {
                            params.put(pair.substring(0, eq), pair.substring(eq + 1));
                        } else {
                            params.put(pair, "");
                        }
                    }
                    StringBuilder sb = new StringBuilder();
                    for (Map.Entry<String, String> e : params.entrySet()) {
                        if (sb.length() > 0) sb.append('&');
                        sb.append(e.getKey()).append('=').append(e.getValue());
                    }
                    sortedQuery = sb.toString();
                }
            } catch (Exception ignored) {
                path = rawUrl;
            }

            String pathAndQuery = sortedQuery.isEmpty() ? path : path + "?" + sortedQuery;

            String body = req.getBody() == null ? "" : req.getBody();
            String bodyHash = sha256hex(body.getBytes(StandardCharsets.UTF_8));

            String pattern  = req.getPattern() == null ? "" : req.getPattern();
            String users    = String.valueOf(req.getUsers());
            String think    = String.valueOf(req.getThinkTimeMs());
            StepPlan plan   = req.getStepPlan();
            String mode     = plan != null ? "STEP" : "FIXED";

            StringBuilder fp = new StringBuilder();
            fp.append(method).append('|')
              .append(pathAndQuery).append('|')
              .append(bodyHash).append('|')
              .append(pattern).append('|')
              .append(users).append('|')
              .append(think).append('|')
              .append(mode);

            if (plan != null) {
                fp.append('|').append(plan.startUsers())
                  .append('|').append(plan.stepUsers())
                  .append('|').append(plan.stepDurationSec());
            }

            return sha256hex(fp.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            // Fallback: use run id so it never matches anything else
            return run.getId() == null ? "unknown" : run.getId();
        }
    }

    private static String sha256hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(data);
        StringBuilder hex = new StringBuilder(hash.length * 2);
        for (byte b : hash) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
