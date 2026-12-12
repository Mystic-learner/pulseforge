package com.pulseforge.worker;

import com.pulseforge.model.Metrics;
import com.pulseforge.model.Observation;
import com.pulseforge.model.Pattern;
import com.pulseforge.model.Sample;
import org.HdrHistogram.Histogram;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Accumulates observations from worker virtual threads and produces one Sample per second.
 * Uses HdrHistogram for cumulative percentiles — fixed memory regardless of request count.
 * Per-second percentiles are computed exactly from that second's (small) observation list.
 */
public class RunSampler {
    private static final long MAX_LATENCY_MS = 60_000L;

    private final List<Map<String, Object>> vuCountBySecond;
    private final Histogram histogram = new Histogram(MAX_LATENCY_MS, 3);
    private final ConcurrentLinkedQueue<Observation> incoming = new ConcurrentLinkedQueue<>();

    private int second = 0;
    private long totalRequests = 0;
    private long totalErrors = 0;

    public RunSampler(Pattern pattern, int users, int durationSeconds) {
        this.vuCountBySecond = PatternScheduler.preview(pattern, users, durationSeconds);
    }

    /** Called from worker virtual threads — lock-free. */
    public void accept(Observation obs) {
        incoming.offer(obs);
    }

    /**
     * Called once per second by the scheduled ticker.
     * Drains all pending observations, builds a Sample, advances the second counter.
     * Returns null if no requests completed in this second (gap in chart, not a fake zero).
     */
    public Sample tick() {
        List<Observation> window = drain();
        int s = second++;
        int active = s < vuCountBySecond.size()
            ? (int) vuCountBySecond.get(s).get("activeUsers")
            : 0;

        int req = window.size();
        int err = (int) window.stream().filter(o -> !o.success()).count();

        if (req == 0) {
            return null; // gap — no fake zero
        }

        // Per-second exact percentiles (small list, no need for histogram)
        List<Double> latencies = window.stream()
            .map(Observation::latencyMs)
            .sorted(Comparator.naturalOrder())
            .toList();
        Double p50 = MetricAggregator.percentile(latencies, 0.50);
        Double p95 = MetricAggregator.percentile(latencies, 0.95);
        Double p99 = MetricAggregator.percentile(latencies, 0.99);
        double avg = latencies.stream().mapToDouble(Double::doubleValue).average().orElse(0);

        // Accumulate into HdrHistogram for cumulative stats
        for (Observation o : window) {
            histogram.recordValue(Math.min(MAX_LATENCY_MS, Math.max(1L, Math.round(o.latencyMs()))));
        }
        totalRequests += req;
        totalErrors   += err;

        Sample.Cumulative cumulative = buildCumulative();
        return new Sample(s, active, req, err, req, p50, p95, p99, avg, cumulative);
    }

    /** Drains remaining observations after the worker finishes. */
    public Sample flush() {
        return tick();
    }

    public Metrics getCumulativeMetrics() {
        Metrics m = new Metrics();
        m.setRequestCount((int) Math.min(totalRequests, Integer.MAX_VALUE));
        m.setSuccessCount((int) Math.min(totalRequests - totalErrors, Integer.MAX_VALUE));
        m.setErrorCount((int) Math.min(totalErrors, Integer.MAX_VALUE));
        if (histogram.getTotalCount() > 0) {
            m.setP50Ms((double) histogram.getValueAtPercentile(50.0));
            m.setP95Ms((double) histogram.getValueAtPercentile(95.0));
            m.setP99Ms((double) histogram.getValueAtPercentile(99.0));
            m.setAvgLatencyMs(histogram.getMean());
        }
        if (totalRequests > 0 && second > 0) {
            m.setThroughput((double) totalRequests / second);
            m.setErrorRate((double) totalErrors / totalRequests);
        }
        return m;
    }

    private List<Observation> drain() {
        List<Observation> window = new ArrayList<>();
        Observation obs;
        while ((obs = incoming.poll()) != null) {
            window.add(obs);
        }
        return window;
    }

    private Sample.Cumulative buildCumulative() {
        Double cp50 = histogram.getTotalCount() > 0 ? (double) histogram.getValueAtPercentile(50.0) : null;
        Double cp95 = histogram.getTotalCount() > 0 ? (double) histogram.getValueAtPercentile(95.0) : null;
        Double cp99 = histogram.getTotalCount() > 0 ? (double) histogram.getValueAtPercentile(99.0) : null;
        Double cavg = histogram.getTotalCount() > 0 ? histogram.getMean() : null;
        double errorRate = totalRequests > 0 ? (double) totalErrors / totalRequests : 0;
        return new Sample.Cumulative(totalRequests, totalErrors, errorRate, cp50, cp95, cp99, cavg);
    }
}
