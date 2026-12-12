package com.pulseforge.worker;

import com.pulseforge.model.Observation;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.StepPlan;
import com.pulseforge.model.StepVerdict;
import com.pulseforge.repository.RunStepRepository;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Orchestrates the staircase (breaking-point) execution.
 * For each step: runs a warmup phase (fed to global sampler only), then a
 * measurement phase (fed to both global sampler and a per-step accumulator).
 * After collecting the measurement window, evaluates the SLO and records the verdict.
 * Stops early after {@code plan.confirmSteps()} consecutive FAIL verdicts.
 */
@Component
public class StepRunner {
    private final LoadWorker worker;
    private final RunStepRepository stepRepo;
    private final RunEventBus eventBus;

    public StepRunner(LoadWorker worker, RunStepRepository stepRepo, RunEventBus eventBus) {
        this.worker   = worker;
        this.stepRepo = stepRepo;
        this.eventBus = eventBus;
    }

    public void runAllSteps(Run run, StepPlan plan, RunSampler globalSampler,
                            AtomicInteger currentVus, AtomicBoolean cancelFlag) {
        int consecutiveFails = 0;

        for (int i = 0; i < plan.stepCount() && !cancelFlag.get(); i++) {
            int users = plan.usersAtStep(i);
            currentVus.set(users);

            // Warmup: observations go to the global sampler only (not measured)
            if (plan.warmupSec() > 0) {
                worker.executeFixed(run, users, plan.warmupSec(), globalSampler::accept, cancelFlag);
                if (cancelFlag.get()) break;
            }

            // Measure: observations go to global sampler AND per-step queue
            ConcurrentLinkedQueue<Observation> stepObs = new ConcurrentLinkedQueue<>();
            Consumer<Observation> measureConsumer = obs -> {
                globalSampler.accept(obs);
                stepObs.offer(obs);
            };
            worker.executeFixed(run, users, plan.measureSec(), measureConsumer, cancelFlag);
            if (cancelFlag.get()) break;

            // Evaluate the measurement window
            List<Observation> window = new ArrayList<>(stepObs);
            int requests = window.size();
            int errors   = (int) window.stream().filter(o -> !o.success()).count();
            List<Double> latencies = window.stream().map(Observation::latencyMs).sorted().toList();
            Double p95       = latencies.isEmpty() ? null : MetricAggregator.percentile(latencies, 0.95);
            Double errorRate = requests > 0 ? (double) errors / requests : null;

            StepVerdict verdict = SloEvaluator.evaluate(
                requests, p95, errorRate,
                plan.sloP95Ms(), plan.sloMaxErrorRate(), plan.minRequestsPerStep()
            );

            RunStep step = new RunStep(run.getId(), i, users,
                verdict.verdict(), verdict.machineReason(), verdict.humanReason(),
                requests, p95, errorRate, Instant.now());
            stepRepo.insert(step);
            eventBus.publishStep(run.getId(), step);

            if (verdict.isFail()) {
                consecutiveFails++;
                if (consecutiveFails >= plan.confirmSteps()) break;
            } else {
                // PASS or NO_DATA: reset the consecutive-fail streak
                consecutiveFails = 0;
            }
        }
    }
}
