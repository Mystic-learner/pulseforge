package com.pulseforge.worker;

import com.pulseforge.model.Pattern;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PatternScheduler {
    private PatternScheduler() {}

    public record VuSchedule(long startMs, long stopMs) {}

    /**
     * Returns the window [startMs, stopMs) during which a given virtual user is active,
     * relative to the start of the run.
     */
    public static VuSchedule schedule(Pattern pattern, int index, int users, int durationSeconds) {
        long durationMs = durationSeconds * 1000L;
        return switch (pattern) {
            case BASELINE -> new VuSchedule(0, durationMs);
            case RAMP_UP -> {
                // Spread starts evenly across the first half; all VUs stay until the end.
                long startMs = users <= 1 ? 0 : (durationMs / 2) * index / (users - 1);
                yield new VuSchedule(startMs, durationMs);
            }
            case SPIKE -> {
                // steadyCount users (10%, min 1) run the full duration.
                // The rest are only active from 40% to 70% — the spike window.
                int steadyCount = Math.max(1, users / 10);
                if (index < steadyCount) {
                    yield new VuSchedule(0, durationMs);
                } else {
                    long spikeStart = (long) (durationMs * 0.40);
                    long spikeStop  = (long) (durationMs * 0.70);
                    yield new VuSchedule(spikeStart, spikeStop);
                }
            }
        };
    }

    /**
     * Returns active-user count for each second of the run, as
     * [{second: 0, activeUsers: N}, ...]. Used by the preview endpoint and the frontend chart.
     * Both the preview and the worker use this same function, so the picture can't lie.
     */
    public static List<Map<String, Object>> preview(Pattern pattern, int users, int durationSeconds) {
        List<Map<String, Object>> result = new ArrayList<>(durationSeconds);
        for (int s = 0; s < durationSeconds; s++) {
            int active = 0;
            for (int i = 0; i < users; i++) {
                VuSchedule sched = schedule(pattern, i, users, durationSeconds);
                long tMs = s * 1000L;
                if (tMs >= sched.startMs() && tMs < sched.stopMs()) {
                    active++;
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("second", s);
            row.put("activeUsers", active);
            result.add(row);
        }
        return result;
    }
}
