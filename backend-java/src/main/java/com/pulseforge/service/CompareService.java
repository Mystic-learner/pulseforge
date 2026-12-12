package com.pulseforge.service;

import com.pulseforge.model.CompareResult;
import com.pulseforge.model.CompareThresholds;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.repository.RunRepository;
import com.pulseforge.repository.RunSampleRepository;
import com.pulseforge.repository.RunStepRepository;
import com.pulseforge.worker.ComparabilityChecker;
import com.pulseforge.worker.ComparisonEngine;
import com.pulseforge.worker.RunFingerprint;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

@Service
public class CompareService {

    private final RunRepository        runRepo;
    private final RunSampleRepository  sampleRepo;
    private final RunStepRepository    stepRepo;

    public CompareService(RunRepository runRepo,
                          RunSampleRepository sampleRepo,
                          RunStepRepository stepRepo) {
        this.runRepo    = runRepo;
        this.sampleRepo = sampleRepo;
        this.stepRepo   = stepRepo;
    }

    public CompareResult compare(String baselineId, String currentId, CompareThresholds thresholds) {
        if (baselineId.equals(currentId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot compare a run with itself");
        }

        Run baseline = runRepo.findById(baselineId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Baseline run not found: " + baselineId));
        Run current = runRepo.findById(currentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Current run not found: " + currentId));

        ComparabilityChecker.CheckResult check =
            ComparabilityChecker.check(baseline, current, thresholds);

        List<RunSample> bSamples = sampleRepo.findByRunId(baselineId);
        List<RunSample> cSamples = sampleRepo.findByRunId(currentId);
        List<RunStep>   bSteps   = stepRepo.findByRunId(baselineId);
        List<RunStep>   cSteps   = stepRepo.findByRunId(currentId);

        return ComparisonEngine.compute(
            baseline, current,
            bSamples, cSamples,
            bSteps,   cSteps,
            check, thresholds
        );
    }

    public CompareResult compareWithBaseline(String currentId, CompareThresholds thresholds) {
        Run current = runRepo.findById(currentId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "Run not found: " + currentId));

        String currentFp = RunFingerprint.compute(current);

        Run baselineRun = runRepo.findAllBaselines().stream()
            .filter(b -> !b.getId().equals(currentId))
            .filter(b -> RunFingerprint.compute(b).equals(currentFp))
            .findFirst()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                "No baseline set for this test"));

        return compare(baselineRun.getId(), currentId, thresholds);
    }

    @Transactional
    public void setBaseline(String id) {
        Run run = runRepo.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found: " + id));

        if (run.getStatus() != RunStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Only completed runs can be set as baselines");
        }

        String fingerprint = RunFingerprint.compute(run);

        // Clear any existing baselines with the same fingerprint
        List<Run> existingBaselines = runRepo.findAllBaselines();
        for (Run existing : existingBaselines) {
            if (!existing.getId().equals(id)
                    && RunFingerprint.compute(existing).equals(fingerprint)) {
                runRepo.setIsBaseline(existing.getId(), false);
            }
        }

        runRepo.setIsBaseline(id, true);
    }

    public void clearBaseline(String id) {
        runRepo.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found: " + id));
        runRepo.setIsBaseline(id, false);
    }

    public List<Run> getHistory(String id, int limit) {
        Run target = runRepo.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found: " + id));

        String targetFp = RunFingerprint.compute(target);
        int fetch = Math.min(limit * 5, 200);

        return runRepo.findCompletedNewestFirst(fetch).stream()
            .filter(r -> !r.getId().equals(id))
            .filter(r -> RunFingerprint.compute(r).equals(targetFp))
            .sorted(Comparator.comparing(Run::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
            .limit(limit)
            .collect(Collectors.toList());
    }
}
