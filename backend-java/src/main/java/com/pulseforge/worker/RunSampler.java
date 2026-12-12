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
import java.util.function.IntSupplier;

public class RunSampler {
    // Record in microseconds so cumulative percentiles are fractional-ms, not rounded whole-ms.
    private static final long MAX_LATENCY_US = 60_000_000L; // 60 s in µs

    private final List<Map<String, Object>> vuCountBySecond;
    private final IntSupplier activeUsersSupplier; // non-null only in stepped mode
    private final Histogram histogram = new Histogram(MAX_LATENCY_US, 3);
    private final ConcurrentLinkedQueue<Observation> incoming = new ConcurrentLinkedQueue<>();
    // Wall-clock start for accurate throughput — not tick count, which includes extra flush ticks.
    private final long startMs = System.currentTimeMillis();

    private int second = 0;
    private long totalRequests = 0;
    private long totalErrors = 0;

    /** Pattern-based mode: VU schedule is precomputed from the pattern. */
    public RunSampler(Pattern pattern, int users, int durationSeconds) {
        this.vuCountBySecond = PatternScheduler.preview(pattern, users, durationSeconds);
        this.activeUsersSupplier = null;
    }

    /**
     * Stepped mode: caller owns an {@link IntSupplier} (e.g. {@code AtomicInteger::get})
     * and updates it at each step boundary. The sampler polls it on every tick.
     */
    public RunSampler(IntSupplier activeUsersSupplier) {
        this.activeUsersSupplier = activeUsersSupplier;
        this.vuCountBySecond = null;
    }

    /** Called from worker virtual threads — lock-free. */
    public void accept(Observation obs) {
        incoming.offer(obs);
    }

    /** Called once per second by the scheduled ticker. Synchronized to prevent status race. */
    public synchronized Sample tick() {
        List<Observation> window = drain();
        int s = second++;
        int req = window.size();

        int active;
        if (activeUsersSupplier != null) {
            active = activeUsersSupplier.getAsInt();
        } else {
            active = s < vuCountBySecond.size()
                ? (int) vuCountBySecond.get(s).get("activeUsers") : 0;
        }

        if (req == 0) return null;

        int err    = (int) window.stream().filter(o -> !o.success()).count();
        int err4xx = (int) window.stream().filter(o -> o.statusCode() >= 400 && o.statusCode() < 500).count();
        int err5xx = (int) window.stream().filter(o -> o.statusCode() >= 500).count();
        int errNet = (int) window.stream().filter(o -> o.statusCode() == 0).count();

        List<Double> latencies = window.stream()
            .map(Observation::latencyMs).sorted(Comparator.naturalOrder()).toList();
        Double p50 = MetricAggregator.percentile(latencies, 0.50);
        Double p95 = MetricAggregator.percentile(latencies, 0.95);
        Double p99 = MetricAggregator.percentile(latencies, 0.99);
        double avg = latencies.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        double max = latencies.get(latencies.size() - 1);

        for (Observation o : window) {
            histogram.recordValue(Math.min(MAX_LATENCY_US, Math.max(1L, Math.round(o.latencyMs() * 1000))));
        }
        totalRequests += req;
        totalErrors   += err;

        return new Sample(s, active, req, err, err4xx, err5xx, errNet, req, p50, p95, p99, avg, max, buildCumulative());
    }

    public synchronized Sample flush() {
        return tick();
    }

    public synchronized Metrics getCumulativeMetrics() {
        Metrics m = new Metrics();
        m.setRequestCount((int) Math.min(totalRequests, Integer.MAX_VALUE));
        m.setSuccessCount((int) Math.min(totalRequests - totalErrors, Integer.MAX_VALUE));
        m.setErrorCount((int) Math.min(totalErrors, Integer.MAX_VALUE));
        if (histogram.getTotalCount() > 0) {
            m.setP50Ms(histogram.getValueAtPercentile(50.0) / 1000.0);
            m.setP95Ms(histogram.getValueAtPercentile(95.0) / 1000.0);
            m.setP99Ms(histogram.getValueAtPercentile(99.0) / 1000.0);
            m.setAvgLatencyMs(histogram.getMean() / 1000.0);
        }
        if (totalRequests > 0) {
            // Divide by real elapsed seconds, not the tick counter (which includes an extra flush tick).
            double elapsedSec = Math.max(1.0, (System.currentTimeMillis() - startMs) / 1000.0);
            m.setThroughput(totalRequests / elapsedSec);
            m.setErrorRate((double) totalErrors / totalRequests);
        }
        return m;
    }

    private List<Observation> drain() {
        List<Observation> window = new ArrayList<>();
        Observation obs;
        while ((obs = incoming.poll()) != null) window.add(obs);
        return window;
    }

    private Sample.Cumulative buildCumulative() {
        Double cp50 = histogram.getTotalCount() > 0 ? histogram.getValueAtPercentile(50.0) / 1000.0 : null;
        Double cp95 = histogram.getTotalCount() > 0 ? histogram.getValueAtPercentile(95.0) / 1000.0 : null;
        Double cp99 = histogram.getTotalCount() > 0 ? histogram.getValueAtPercentile(99.0) / 1000.0 : null;
        Double cavg = histogram.getTotalCount() > 0 ? histogram.getMean() / 1000.0 : null;
        double errorRate = totalRequests > 0 ? (double) totalErrors / totalRequests : 0;
        return new Sample.Cumulative(totalRequests, totalErrors, errorRate, cp50, cp95, cp99, cavg);
    }
}
