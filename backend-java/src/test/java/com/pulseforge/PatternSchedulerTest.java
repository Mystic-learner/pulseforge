package com.pulseforge;

import com.pulseforge.model.Pattern;
import com.pulseforge.worker.PatternScheduler;
import com.pulseforge.worker.PatternScheduler.VuSchedule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PatternSchedulerTest {

    // ── BASELINE ────────────────────────────────────────────────────────────

    @Test
    void baselineStartsEveryoneAtZero() {
        for (int i = 0; i < 10; i++) {
            VuSchedule s = PatternScheduler.schedule(Pattern.BASELINE, i, 10, 30);
            assertEquals(0, s.startMs(), "VU " + i + " should start at 0");
            assertEquals(30_000L, s.stopMs());
        }
    }

    // ── RAMP_UP ──────────────────────────────────────────────────────────────

    @Test
    void rampUpSpreadsStartsAcrossFirstHalf() {
        int users = 10, duration = 30;
        long halfMs = duration * 1000L / 2;
        for (int i = 0; i < users; i++) {
            VuSchedule s = PatternScheduler.schedule(Pattern.RAMP_UP, i, users, duration);
            assertTrue(s.startMs() >= 0 && s.startMs() <= halfMs,
                "VU " + i + " start should be in first half, got " + s.startMs());
            assertEquals(duration * 1000L, s.stopMs(), "All VUs should run to the end");
        }
        // First VU starts at 0, last starts at the half-way mark
        VuSchedule first = PatternScheduler.schedule(Pattern.RAMP_UP, 0,          users, duration);
        VuSchedule last  = PatternScheduler.schedule(Pattern.RAMP_UP, users - 1,  users, duration);
        assertEquals(0, first.startMs());
        assertEquals(halfMs, last.startMs());
    }

    @Test
    void rampUpSingleUserStartsAtZero() {
        VuSchedule s = PatternScheduler.schedule(Pattern.RAMP_UP, 0, 1, 10);
        assertEquals(0, s.startMs());
    }

    // ── SPIKE ────────────────────────────────────────────────────────────────

    @Test
    void spikeSteadyCrowdRunsFullDuration() {
        int users = 10, duration = 30;
        // steadyCount = max(1, 10/10) = 1
        VuSchedule steady = PatternScheduler.schedule(Pattern.SPIKE, 0, users, duration);
        assertEquals(0, steady.startMs());
        assertEquals(duration * 1000L, steady.stopMs());
    }

    @Test
    void spikeBurstUsersActiveInMiddlePhaseOnly() {
        int users = 10, duration = 30;
        long dMs = duration * 1000L;
        for (int i = 1; i < users; i++) {   // indices 1-9 are burst users
            VuSchedule s = PatternScheduler.schedule(Pattern.SPIKE, i, users, duration);
            assertEquals((long)(dMs * 0.40), s.startMs(), "burst VU " + i + " startMs");
            assertEquals((long)(dMs * 0.70), s.stopMs(),  "burst VU " + i + " stopMs");
        }
    }

    @Test
    void spikePreviewHasThreeClearPhases() {
        List<Map<String, Object>> preview = PatternScheduler.preview(Pattern.SPIKE, 10, 30);
        // Phase 1 [0-11s]: steadyCount=1 user
        int phase1 = (int) preview.get(0).get("activeUsers");
        // Phase 2 [12-20s]: all 10 users
        int phase2 = (int) preview.get(14).get("activeUsers");
        // Phase 3 [21-29s]: back to 1 user
        int phase3 = (int) preview.get(25).get("activeUsers");
        assertTrue(phase2 > phase1, "phase2 should have more users than phase1");
        assertTrue(phase2 > phase3, "phase2 should have more users than phase3");
        assertEquals(phase1, phase3, "phase1 and phase3 steady crowd size should match");
    }

    // ── PATTERN PARSING ──────────────────────────────────────────────────────

    @Test
    void unknownPatternReturns400() {
        // "rampup" (no separator) is intentionally invalid
        assertThrows(Exception.class, () -> Pattern.fromValue("rampup"));
        assertThrows(Exception.class, () -> Pattern.fromValue("UNKNOWN"));
    }

    @Test
    void patternParsingIsCaseInsensitiveAndAcceptsHyphen() {
        assertEquals(Pattern.BASELINE, Pattern.fromValue("baseline"));
        assertEquals(Pattern.RAMP_UP,  Pattern.fromValue("ramp-up"));
        assertEquals(Pattern.RAMP_UP,  Pattern.fromValue("RAMP_UP"));
        assertEquals(Pattern.SPIKE,    Pattern.fromValue("spike"));
    }

    // ── PREVIEW SHAPE ────────────────────────────────────────────────────────

    @Test
    void previewLengthMatchesDurationSeconds() {
        List<Map<String, Object>> preview = PatternScheduler.preview(Pattern.BASELINE, 5, 20);
        assertEquals(20, preview.size());
        preview.forEach(row -> assertEquals(5, row.get("activeUsers")));
    }
}
