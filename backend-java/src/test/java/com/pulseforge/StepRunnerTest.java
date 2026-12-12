package com.pulseforge;

import com.pulseforge.model.Metrics;
import com.pulseforge.model.Observation;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.StepPlan;
import com.pulseforge.repository.RunStepRepository;
import com.pulseforge.worker.LoadWorker;
import com.pulseforge.worker.RunEventBus;
import com.pulseforge.worker.RunSampler;
import com.pulseforge.worker.StepRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.stubbing.Answer;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StepRunnerTest {

    @Mock LoadWorker      worker;
    @Mock RunStepRepository stepRepo;
    @Mock RunEventBus     eventBus;

    private StepRunner   runner;
    private AtomicInteger currentVus;
    private AtomicBoolean cancelFlag;
    private Run          run;
    private RunSampler   sampler;

    // Plan: startUsers=10 stepUsers=10 maxUsers=50 → 5 steps
    // stepDurationSec=15 warmupSec=3 → measureSec=12
    // sloP95Ms=100  sloMaxErrorRate=0.1  minRequestsPerStep=10  confirmSteps=2
    private static final StepPlan PLAN = StepPlan.of(10, 10, 15, 3, 50, 100.0, 0.10, 10, 2, 0, 600);

    private static final double LOW_LATENCY  = 10.0;   // → PASS
    private static final double HIGH_LATENCY = 9999.0; // → FAIL

    @BeforeEach
    void setup() {
        runner     = new StepRunner(worker, stepRepo, eventBus);
        currentVus = new AtomicInteger(0);
        cancelFlag = new AtomicBoolean(false);
        sampler    = new RunSampler(currentVus::get);
        run        = makeRun();
        // Warmup calls do nothing by default (void mock)
    }

    // ── PASS / FAIL routing ───────────────────────────────────────────────────

    @Test
    void allStepsPassWhenLatencyUnderBudget() {
        injectMeasureObs(LOW_LATENCY);
        runner.runAllSteps(run, PLAN, sampler, currentVus, cancelFlag);
        // All 5 steps ran and were inserted
        verify(stepRepo, times(PLAN.stepCount())).insert(any());
    }

    // ── break condition ───────────────────────────────────────────────────────

    @Test
    void breaksAfterConfirmStepsConsecutiveFails() {
        // Steps 0,1 → PASS; steps 2,3 → FAIL; break at step 3 (2nd consecutive FAIL)
        int[] call = {0};
        doAnswer(obs(call, LOW_LATENCY, LOW_LATENCY, HIGH_LATENCY, HIGH_LATENCY))
            .when(worker).executeFixed(any(), anyInt(), eq(PLAN.measureSec()), any(), any());

        runner.runAllSteps(run, PLAN, sampler, currentVus, cancelFlag);

        verify(stepRepo, times(4)).insert(any()); // steps 0–3, NOT 5
    }

    @Test
    void resetsConsecutiveFailCountOnPass() {
        // FAIL(0), PASS(1), FAIL(2), FAIL(3) → break at step 3 (2nd consecutive FAIL)
        // Without reset, would break at step 1 (FAIL already from step 0)
        int[] call = {0};
        doAnswer(obs(call, HIGH_LATENCY, LOW_LATENCY, HIGH_LATENCY, HIGH_LATENCY))
            .when(worker).executeFixed(any(), anyInt(), eq(PLAN.measureSec()), any(), any());

        runner.runAllSteps(run, PLAN, sampler, currentVus, cancelFlag);

        verify(stepRepo, times(4)).insert(any()); // 4 steps (not 2 without the reset)
    }

    @Test
    void noDataDoesNotTriggerBreakEvenAfterFail() {
        // All measure windows return 0 observations → NO_DATA → resets consecutive-fail counter
        // Worker.executeFixed does nothing by default → empty stepObs → NO_DATA
        runner.runAllSteps(run, PLAN, sampler, currentVus, cancelFlag);

        // All 5 steps ran: NO_DATA never breaks
        verify(stepRepo, times(PLAN.stepCount())).insert(any());
    }

    @Test
    void noDataResetsFailStreak() {
        // FAIL(0), NO_DATA(1), FAIL(2), FAIL(3) → break at step 3 (confirmSteps=2)
        // If NO_DATA didn't reset, it would break at step 2 (FAIL,NO_DATA treated as FAIL)
        int[] call = {0};
        doAnswer(obs(call, HIGH_LATENCY, 0 /* no obs → NO_DATA */, HIGH_LATENCY, HIGH_LATENCY))
            .when(worker).executeFixed(any(), anyInt(), eq(PLAN.measureSec()), any(), any());

        runner.runAllSteps(run, PLAN, sampler, currentVus, cancelFlag);

        // 4 steps: 0,1,2,3 (NOT 3 — NO_DATA resets the streak so we need step 3 for the 2nd consecutive FAIL)
        verify(stepRepo, times(4)).insert(any());
    }

    // ── cancellation ─────────────────────────────────────────────────────────

    @Test
    void cancelFlagAbortsBeforeFirstStep() {
        cancelFlag.set(true);
        runner.runAllSteps(run, PLAN, sampler, currentVus, cancelFlag);
        verify(stepRepo, never()).insert(any());
        verify(worker, never()).executeFixed(any(), anyInt(), anyInt(), any(), any());
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static Run makeRun() {
        RunRequest req = new RunRequest();
        req.setUrl("http://localhost:8081/api/checkout");
        req.setMethod("GET");
        req.setUsers(10);
        req.setDurationSeconds(15);
        req.setPattern("BASELINE");
        return new Run("step-test-run", req, RunStatus.RUNNING, new Metrics(), Instant.now());
    }

    /** Injects N observations with the given latency for every measure call. */
    private void injectMeasureObs(double latencyMs) {
        doAnswer(injectN(10, latencyMs))
            .when(worker).executeFixed(any(), anyInt(), eq(PLAN.measureSec()), any(), any());
    }

    /**
     * Returns an Answer that, on the i-th measure call, injects observations with
     * latency[i] ms. If the latency value is 0, injects nothing (→ NO_DATA).
     */
    @SuppressWarnings("unchecked")
    private static Answer<Void> obs(int[] callIdx, double... latencies) {
        return inv -> {
            int idx = callIdx[0]++;
            if (idx < latencies.length && latencies[idx] > 0) {
                Consumer<Observation> cb = inv.getArgument(3);
                for (int k = 0; k < 10; k++) {
                    cb.accept(new Observation(latencies[idx], 200, true, 0L));
                }
            }
            return null;
        };
    }

    @SuppressWarnings("unchecked")
    private static Answer<Void> injectN(int n, double latencyMs) {
        return inv -> {
            Consumer<Observation> cb = inv.getArgument(3);
            for (int k = 0; k < n; k++) {
                cb.accept(new Observation(latencyMs, 200, true, 0L));
            }
            return null;
        };
    }
}
