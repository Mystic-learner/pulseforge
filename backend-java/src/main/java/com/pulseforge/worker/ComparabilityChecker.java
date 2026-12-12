package com.pulseforge.worker;

import com.pulseforge.model.CompareThresholds;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.SloRules;
import com.pulseforge.model.StepPlan;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

public final class ComparabilityChecker {
    private ComparabilityChecker() {}

    public record CheckResult(List<String> blockers, List<String> warnings) {
        public boolean isComparable() { return blockers.isEmpty(); }
    }

    public static CheckResult check(Run baseline, Run current, CompareThresholds thresholds) {
        if (baseline.getId() != null && baseline.getId().equals(current.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot compare a run with itself");
        }

        List<String> blockers = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        // Status checks
        if (baseline.getStatus() != RunStatus.COMPLETED) {
            blockers.add("Baseline run did not complete (status: " + baseline.getStatus() + ")");
        }
        if (current.getStatus() != RunStatus.COMPLETED) {
            blockers.add("Current run did not complete (status: " + current.getStatus() + ")");
        }

        // Mode mismatch
        boolean baselineIsStep = baseline.getRequest().getStepPlan() != null;
        boolean currentIsStep  = current.getRequest().getStepPlan() != null;
        if (baselineIsStep != currentIsStep) {
            blockers.add("One run is a breaking-point run and the other is not");
        }

        // Method
        String bMethod = nvl(baseline.getRequest().getMethod(), "").toUpperCase().trim();
        String cMethod = nvl(current.getRequest().getMethod(),  "").toUpperCase().trim();
        if (!bMethod.equals(cMethod)) {
            blockers.add("Different HTTP method: " + bMethod + " vs " + cMethod);
        }

        // Path and query
        String[] bPQ = pathAndQuery(baseline.getRequest().getUrl());
        String[] cPQ = pathAndQuery(current.getRequest().getUrl());
        if (!bPQ[0].equals(cPQ[0])) {
            blockers.add("Different request path");
        }
        if (!bPQ[1].equals(cPQ[1])) {
            blockers.add("Different query parameters");
        }

        // Body hash
        String bBodyHash = bodyHash(baseline.getRequest().getBody());
        String cBodyHash = bodyHash(current.getRequest().getBody());
        if (!bBodyHash.equals(cBodyHash)) {
            blockers.add("Request body differs");
        }

        // Fixed-load specific checks
        if (!baselineIsStep && !currentIsStep) {
            int bUsers = baseline.getRequest().getUsers();
            int cUsers = current.getRequest().getUsers();
            if (bUsers != cUsers) {
                blockers.add("Different user count: " + bUsers + " vs " + cUsers);
            }

            String bPattern = nvl(baseline.getRequest().getPattern(), "");
            String cPattern = nvl(current.getRequest().getPattern(), "");
            if (!bPattern.equals(cPattern)) {
                blockers.add("Different load pattern: " + bPattern + " vs " + cPattern);
            }

            int bThink = baseline.getRequest().getThinkTimeMs();
            int cThink = current.getRequest().getThinkTimeMs();
            if (bThink != cThink) {
                blockers.add("Different think time: " + bThink + "ms vs " + cThink + "ms");
            }

            int bDur = baseline.getRequest().getDurationSeconds();
            int cDur = current.getRequest().getDurationSeconds();
            if (bDur > 0 && cDur > 0) {
                double ratio = Math.abs(bDur - cDur) / (double) Math.max(bDur, cDur);
                if (ratio > 0.20) {
                    blockers.add("Run durations differ by more than 20%: " + bDur + "s vs " + cDur + "s");
                }
            }
        }

        // Step-run specific checks
        if (baselineIsStep && currentIsStep) {
            StepPlan bp = baseline.getRequest().getStepPlan();
            StepPlan cp = current.getRequest().getStepPlan();
            if (bp.startUsers() != cp.startUsers()
                    || bp.stepUsers() != cp.stepUsers()
                    || bp.stepDurationSec() != cp.stepDurationSec()) {
                blockers.add("Breaking-point plans differ");
            }
        }

        // Min requests
        if (baseline.getMetrics() != null
                && baseline.getMetrics().getRequestCount() < thresholds.minRequestsPerRun()) {
            blockers.add("Too few requests in baseline ("
                + baseline.getMetrics().getRequestCount()
                + ", minimum " + thresholds.minRequestsPerRun() + ")");
        }
        if (current.getMetrics() != null
                && current.getMetrics().getRequestCount() < thresholds.minRequestsPerRun()) {
            blockers.add("Too few requests in current ("
                + current.getMetrics().getRequestCount()
                + ", minimum " + thresholds.minRequestsPerRun() + ")");
        }

        // ── Warnings ──────────────────────────────────────────────────────────

        // Different host/port
        String bHost = hostPort(baseline.getResolvedUrl());
        String cHost = hostPort(current.getResolvedUrl());
        if (!bHost.isEmpty() && !cHost.isEmpty() && !bHost.equals(cHost)) {
            warnings.add("Runs target different hosts");
        }

        // More than 30 days apart
        if (baseline.getCreatedAt() != null && current.getCreatedAt() != null) {
            long days = Math.abs(ChronoUnit.DAYS.between(baseline.getCreatedAt(), current.getCreatedAt()));
            if (days > ComparisonRules.MAX_DAYS_APART) {
                warnings.add("Runs are more than 30 days apart");
            }
        }

        // Header names differ
        var bHeaders = baseline.getRequest().getHeaders();
        var cHeaders = current.getRequest().getHeaders();
        if (bHeaders != null && cHeaders != null) {
            TreeSet<String> bKeys = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            TreeSet<String> cKeys = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            bHeaders.keySet().forEach(bKeys::add);
            cHeaders.keySet().forEach(cKeys::add);
            if (!bKeys.equals(cKeys)) {
                warnings.add("Request header names differ");
            }
        }

        // SLO thresholds differ
        SloRules bSlo = baseline.getSlo();
        SloRules cSlo = current.getSlo();
        if (bSlo != null && cSlo != null && !sloRulesEqual(bSlo, cSlo)) {
            warnings.add("SLO thresholds differ");
        }

        // Incomplete samples
        if (!baseline.isSamplesComplete()) {
            warnings.add("Samples are incomplete for run " + baseline.getId());
        }
        if (!current.isSamplesComplete()) {
            warnings.add("Samples are incomplete for run " + current.getId());
        }

        return new CheckResult(blockers, warnings);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static String nvl(String s, String def) { return s == null ? def : s; }

    private static String[] pathAndQuery(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return new String[]{"", ""};
        try {
            URI uri = new URI(rawUrl);
            String path  = nvl(uri.getPath(), "");
            String query = nvl(uri.getRawQuery(), "");
            // Sort query params for stable comparison
            if (!query.isBlank()) {
                java.util.TreeMap<String, String> params = new java.util.TreeMap<>();
                for (String pair : query.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq >= 0) params.put(pair.substring(0, eq), pair.substring(eq + 1));
                    else params.put(pair, "");
                }
                StringBuilder sb = new StringBuilder();
                for (Map.Entry<String, String> e : params.entrySet()) {
                    if (sb.length() > 0) sb.append('&');
                    sb.append(e.getKey()).append('=').append(e.getValue());
                }
                query = sb.toString();
            }
            return new String[]{path, query};
        } catch (Exception e) {
            return new String[]{rawUrl, ""};
        }
    }

    private static String hostPort(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) return "";
        try {
            URI uri = new URI(rawUrl);
            String host = nvl(uri.getHost(), "");
            int    port = uri.getPort();
            return port > 0 ? host + ":" + port : host;
        } catch (Exception e) {
            return "";
        }
    }

    private static String bodyHash(String body) {
        if (body == null || body.isEmpty()) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(body.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static boolean sloRulesEqual(SloRules a, SloRules b) {
        return nullableEq(a.p95Ms(), b.p95Ms())
            && nullableEq(a.p99Ms(), b.p99Ms())
            && nullableEq(a.maxErrorRate(), b.maxErrorRate())
            && nullableEq(a.minThroughput(), b.minThroughput());
    }

    private static boolean nullableEq(Object a, Object b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.equals(b);
    }
}
