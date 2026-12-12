package com.pulseforge.service;

import com.pulseforge.model.Finding;
import com.pulseforge.model.ReportModel;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.repository.RunRepository;
import com.pulseforge.repository.RunSampleRepository;
import com.pulseforge.repository.RunStepRepository;
import com.pulseforge.worker.HtmlReportRenderer;
import com.pulseforge.worker.MarkdownReportRenderer;
import com.pulseforge.worker.ReportAssembler;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ReportService {

    private final RunRepository runRepository;
    private final RunSampleRepository sampleRepository;
    private final RunStepRepository stepRepository;
    private final ReportAssembler assembler;

    public ReportService(RunRepository runRepository,
                         RunSampleRepository sampleRepository,
                         RunStepRepository stepRepository,
                         ReportAssembler assembler) {
        this.runRepository    = runRepository;
        this.sampleRepository = sampleRepository;
        this.stepRepository   = stepRepository;
        this.assembler        = assembler;
    }

    public ReportModel getReport(String id) {
        Run run = runRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() == RunStatus.QUEUED || run.getStatus() == RunStatus.RUNNING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Report is available when the run finishes.");
        }
        List<RunSample> samples = sampleRepository.findByRunId(id);
        List<RunStep>   steps   = stepRepository.findByRunId(id);
        return assembler.assemble(run, samples, steps);
    }

    public String getReportHtml(String id) {
        Run run = runRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found"));
        if (run.getStatus() == RunStatus.QUEUED || run.getStatus() == RunStatus.RUNNING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                "Report is available when the run finishes.");
        }
        List<RunSample> samples = sampleRepository.findByRunId(id);
        List<RunStep>   steps   = stepRepository.findByRunId(id);
        ReportModel model = assembler.assemble(run, samples, steps);
        return HtmlReportRenderer.render(model, samples);
    }

    public String getReportMd(String id) {
        ReportModel model = getReport(id);
        return MarkdownReportRenderer.render(model);
    }

    /** Backward-compatible shape for the existing /analysis endpoint. */
    public Map<String, Object> getAnalysisLegacy(String id) {
        Run run = runRepository.findById(id).orElse(null);
        if (run == null) return null;

        // Don't throw 409 for QUEUED/RUNNING — legacy endpoint returns data or empty
        if (run.getStatus() == RunStatus.QUEUED || run.getStatus() == RunStatus.RUNNING) {
            List<RunSample> samples = sampleRepository.findByRunId(id);
            List<RunStep>   steps   = stepRepository.findByRunId(id);
            ReportModel model = assembler.assemble(run, samples, steps);
            return toAnalysisShape(model);
        }

        List<RunSample> samples = sampleRepository.findByRunId(id);
        List<RunStep>   steps   = stepRepository.findByRunId(id);
        ReportModel model = assembler.assemble(run, samples, steps);
        return toAnalysisShape(model);
    }

    private static Map<String, Object> toAnalysisShape(ReportModel model) {
        Map<String, Object> result = new LinkedHashMap<>();

        // Pick best diagnosis from findings
        Finding bestFinding = model.findings().stream()
            .min((a, b) -> {
                int rankA = switch (a.severity()) { case CRITICAL -> 0; case WARNING -> 1; default -> 2; };
                int rankB = switch (b.severity()) { case CRITICAL -> 0; case WARNING -> 1; default -> 2; };
                return Integer.compare(rankA, rankB);
            })
            .orElse(null);

        String diagnosis = bestFinding != null ? bestFinding.statement() : "No issues found.";
        result.put("diagnosis", diagnosis);

        // Evidence from best finding, padded with key numbers
        List<String> evidence = new ArrayList<>();
        if (bestFinding != null) {
            for (var e : bestFinding.evidence()) {
                String line = e.label() + ": " + e.value();
                if (e.unit() != null && !e.unit().isEmpty()) line += " " + e.unit();
                evidence.add(line);
            }
        }
        ReportModel.KeyNumbers k = model.keyNumbers();
        if (k.p95Ms() != null) evidence.add("p95 latency: " + k.p95Ms() + " ms");
        if (k.successRate() != null)
            evidence.add("success rate: " + String.format("%.2f%%", k.successRate() * 100));
        if (k.throughput() != null) evidence.add("throughput: " + k.throughput() + " req/s");
        result.put("evidence", evidence);

        return result;
    }
}
