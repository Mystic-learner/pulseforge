package com.pulseforge;

import com.pulseforge.model.Finding;
import com.pulseforge.model.Finding.Severity;
import com.pulseforge.model.Metrics;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.worker.FindingEngine;
import com.pulseforge.worker.ReportRules;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FindingEngineTest {

    // ── all_failed ────────────────────────────────────────────────────────────

    @Test
    void all_failed_fires_at_exactly_100_pct() {
        Run run = run("BASELINE", 10, null, null, 1.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertTrue(f.stream().anyMatch(x -> "all_failed".equals(x.id())));
    }

    @Test
    void all_failed_does_not_fire_at_99_pct() {
        Run run = run("BASELINE", 100, null, null, 0.99);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertFalse(f.stream().anyMatch(x -> "all_failed".equals(x.id())));
    }

    // ── tail_latency ──────────────────────────────────────────────────────────

    @Test
    void tail_latency_fires_at_5x_ratio_with_100_requests() {
        Run run = run("BASELINE", 100, 50.0, 250.0, 0.0);  // p99=250=5*p50=50
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertTrue(f.stream().anyMatch(x -> "tail_latency".equals(x.id())));
    }

    @Test
    void tail_latency_does_not_fire_below_5x() {
        Run run = run("BASELINE", 100, 50.0, 249.0, 0.0); // p99=249 < 5*50=250
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertFalse(f.stream().anyMatch(x -> "tail_latency".equals(x.id())));
    }

    @Test
    void tail_latency_does_not_fire_with_99_requests() {
        Run run = run("BASELINE", 99, 50.0, 300.0, 0.0); // ratio > 5 but < 100 requests
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertFalse(f.stream().anyMatch(x -> "tail_latency".equals(x.id())));
    }

    // ── low_sample_size ────────────────────────────────────────────────────────

    @Test
    void low_sample_size_fires_at_99_requests() {
        Run run = run("BASELINE", 99, 100.0, 110.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertTrue(f.stream().anyMatch(x -> "low_sample_size".equals(x.id())));
    }

    @Test
    void low_sample_size_does_not_fire_at_100_requests() {
        Run run = run("BASELINE", 100, 100.0, 110.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertFalse(f.stream().anyMatch(x -> "low_sample_size".equals(x.id())));
    }

    // ── latency_trend ─────────────────────────────────────────────────────────

    @Test
    void latency_trend_fires_at_50_pct_rise_with_8_graded_per_end() {
        // 32 seconds: first 8 at p95=100ms, last 8 at p95=150ms (50% rise)
        List<RunSample> samples = trendSamples(32, 100.0, 150.0);
        Run run = run("BASELINE", 500, 100.0, 150.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertTrue(f.stream().anyMatch(x -> "latency_trend".equals(x.id())
            && x.severity() == Severity.WARNING), "Expected WARNING trend finding");
    }

    @Test
    void latency_trend_does_not_fire_at_49_pct_rise() {
        // 32 seconds: first 8 at p95=100ms, last 8 at p95=149ms (49% rise)
        List<RunSample> samples = trendSamples(32, 100.0, 149.0);
        Run run = run("BASELINE", 500, 100.0, 149.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertFalse(f.stream().anyMatch(x -> "latency_trend".equals(x.id())
            && x.severity() == Severity.WARNING));
    }

    @Test
    void latency_trend_does_not_fire_with_only_7_graded_per_end() {
        // 32 seconds: first quarter (sec 0-7) but only 7 graded (sec 7 has 1 req < threshold=5)
        // Last quarter (sec 24-31) all 8 graded; rise is 50% — should still NOT fire (first < 8)
        List<RunSample> samples = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            int req;
            if (i < 7)       req = 10;  // seconds 0-6: graded (7 in first quarter)
            else if (i == 7) req = 1;   // second 7: NOT graded (< threshold=5), so first quarter has only 7
            else if (i >= 24) req = 10; // last quarter: 8 graded
            else              req = 10;
            double p95 = (i >= 24) ? 150.0 : 100.0;
            samples.add(sample(i, req, p95));
        }
        Run run = run("BASELINE", 500, 100.0, 150.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertFalse(f.stream().anyMatch(x -> "latency_trend".equals(x.id())
            && x.severity() == Severity.WARNING));
    }

    // ── load_sensitivity ──────────────────────────────────────────────────────

    @Test
    void load_sensitivity_fires_at_1_5x_ratio() {
        // low group: 5 samples at 2 users, p95=100; high group: 5 samples at 10 users, p95=150 (1.5x)
        List<RunSample> samples = loadSensitivitySamples(10, 100.0, 150.0);
        Run run = run("RAMP_UP", 500, 100.0, 150.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertTrue(f.stream().anyMatch(x -> "load_sensitivity".equals(x.id())));
    }

    @Test
    void load_sensitivity_does_not_fire_at_1_49x_ratio() {
        List<RunSample> samples = loadSensitivitySamples(10, 100.0, 149.0);
        Run run = run("RAMP_UP", 500, 100.0, 149.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertFalse(f.stream().anyMatch(x -> "load_sensitivity".equals(x.id())));
    }

    @Test
    void load_sensitivity_does_not_fire_for_baseline_pattern() {
        // Even with big p95 diff, baseline doesn't trigger
        List<RunSample> samples = loadSensitivitySamples(10, 100.0, 300.0);
        Run run = run("BASELINE", 500, 100.0, 300.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertFalse(f.stream().anyMatch(x -> "load_sensitivity".equals(x.id())));
        assertFalse(f.stream().anyMatch(x -> "throughput_flat".equals(x.id())));
    }

    // ── flat healthy run ──────────────────────────────────────────────────────

    @Test
    void flat_healthy_run_no_trend_or_load_findings() {
        // 60 seconds of stable 100ms p95, 100 requests each second, no errors
        List<RunSample> samples = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            samples.add(sample(i, 10, 100.0));
        }
        Run run = run("BASELINE", 600, 100.0, 110.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertFalse(f.stream().anyMatch(x -> "latency_trend".equals(x.id())));
        assertFalse(f.stream().anyMatch(x -> "load_sensitivity".equals(x.id())));
        assertFalse(f.stream().anyMatch(x -> "throughput_flat".equals(x.id())));
    }

    @Test
    void one_noisy_second_does_not_trigger_trend() {
        // 32 seconds of stable p95=100ms, one spike at second 20 → trend median unaffected
        List<RunSample> samples = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            double p95 = (i == 20) ? 500.0 : 100.0;
            samples.add(sample(i, 10, p95));
        }
        Run run = run("BASELINE", 500, 100.0, 110.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, samples, null);
        assertFalse(f.stream().anyMatch(x -> "latency_trend".equals(x.id())
            && x.severity() == Severity.WARNING));
    }

    // ── null safety ───────────────────────────────────────────────────────────

    @Test
    void null_metrics_does_not_crash() {
        Run run = new Run("r1", req("BASELINE"), RunStatus.COMPLETED, null, Instant.now());
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertTrue(f.isEmpty());
    }

    @Test
    void zero_requests_gives_no_latency_or_tail_findings() {
        Run run = run("BASELINE", 0, null, null, null);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), null);
        assertFalse(f.stream().anyMatch(x -> "latency_trend".equals(x.id())));
        assertFalse(f.stream().anyMatch(x -> "tail_latency".equals(x.id())));
    }

    // ── slo_result ────────────────────────────────────────────────────────────

    @Test
    void slo_result_pass_is_info() {
        RunVerdict v = new RunVerdict("PASS", true, false, false, false, null, 100, 50, null, List.of());
        Run run = run("BASELINE", 100, 100.0, 110.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), v);
        assertTrue(f.stream().anyMatch(x -> "slo_result".equals(x.id()) && x.severity() == Severity.INFO));
    }

    @Test
    void slo_result_fail_is_critical() {
        RunVerdict v = new RunVerdict("FAIL", true, false, false, false, "p95 exceeded", 100, 50, null, List.of());
        Run run = run("BASELINE", 100, 100.0, 110.0, 0.0);
        List<Finding> f = FindingEngine.computeFixedLoad(run, List.of(), v);
        assertTrue(f.stream().anyMatch(x -> "slo_result".equals(x.id()) && x.severity() == Severity.CRITICAL));
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static Run run(String pattern, int requests, Double p50, Double p99, Double errorRate) {
        RunRequest req = req(pattern);
        Metrics m = new Metrics();
        m.setRequestCount(requests);
        m.setP50Ms(p50);
        m.setP99Ms(p99);
        m.setP95Ms(p50 != null && p99 != null ? (p50 + p99) / 2 : null);
        m.setErrorRate(errorRate);
        m.setErrorCount(errorRate != null ? (int)(requests * errorRate) : 0);
        m.setSuccessCount(requests - m.getErrorCount());
        m.setThroughput(requests > 0 ? requests / 30.0 : null);
        return new Run("r1", req, RunStatus.COMPLETED, m, Instant.now());
    }

    private static RunRequest req(String pattern) {
        RunRequest r = new RunRequest();
        r.setName("test");
        r.setUrl("http://localhost/test");
        r.setMethod("GET");
        r.setUsers(10);
        r.setDurationSeconds(30);
        r.setPattern(pattern);
        return r;
    }

    private static RunSample sample(int elapsedSec, int requests, double p95) {
        return new RunSample("r1", elapsedSec, Instant.now(),
            5, requests, 0, 0, 0, 0,
            p95 * 0.7, p95 * 0.5, p95, p95 * 1.1, p95 * 1.5);
    }

    /** 32-second samples: first quarter at firstP95, last quarter at lastP95, rest at firstP95. */
    private static List<RunSample> trendSamples(int total, double firstP95, double lastP95) {
        double quarter = (total + 1) / 4.0;
        List<RunSample> samples = new ArrayList<>();
        for (int i = 0; i < total; i++) {
            double p95 = (i < quarter) ? firstP95 : ((i > total - quarter) ? lastP95 : firstP95);
            samples.add(sample(i, 10, p95));
        }
        return samples;
    }

    /** Samples for load sensitivity: 5 seconds at low users (25% of max), 5 at high (90% of max). */
    private static List<RunSample> loadSensitivitySamples(int maxUsers, double lowP95, double highP95) {
        int lowUsers  = (int)(maxUsers * ReportRules.LOAD_LOW_USERS_FRACTION);
        int highUsers = (int)(maxUsers * ReportRules.LOAD_HIGH_USERS_FRACTION);
        List<RunSample> samples = new ArrayList<>();
        for (int i = 0; i < 5; i++) samples.add(sampleWithUsers(i, lowUsers, 10, lowP95));
        for (int i = 5; i < 10; i++) samples.add(sampleWithUsers(i, highUsers, 10, highP95));
        return samples;
    }

    private static RunSample sampleWithUsers(int sec, int users, int requests, double p95) {
        return new RunSample("r1", sec, Instant.now(),
            users, requests, 0, 0, 0, 0,
            p95 * 0.7, p95 * 0.5, p95, p95 * 1.1, p95 * 1.5);
    }
}
