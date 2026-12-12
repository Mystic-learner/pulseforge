package com.pulseforge.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseforge.model.Pattern;
import com.pulseforge.model.ReportModel;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunSample;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunStep;
import com.pulseforge.model.SloRules;
import com.pulseforge.repository.RunSampleRepository;
import com.pulseforge.repository.RunStepRepository;
import com.pulseforge.service.ReportService;
import com.pulseforge.service.RunService;
import com.pulseforge.worker.PatternScheduler;
import com.pulseforge.worker.RunEventBus;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class RunController {
    private final RunService runService;
    private final ReportService reportService;
    private final RunEventBus eventBus;
    private final RunSampleRepository sampleRepo;
    private final RunStepRepository stepRepo;
    private final ObjectMapper mapper;

    public RunController(RunService runService, ReportService reportService,
                         RunEventBus eventBus,
                         RunSampleRepository sampleRepo, RunStepRepository stepRepo,
                         ObjectMapper mapper) {
        this.runService    = runService;
        this.reportService = reportService;
        this.eventBus      = eventBus;
        this.sampleRepo    = sampleRepo;
        this.stepRepo      = stepRepo;
        this.mapper        = mapper;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    // ── runs list (paged) ─────────────────────────────────────────────────────

    @GetMapping("/runs")
    public List<Run> getRuns(
        @RequestParam(defaultValue = "50") int limit,
        @RequestParam(defaultValue = "0")  int offset
    ) {
        return runService.getAllRuns(Math.min(limit, 200), Math.max(offset, 0));
    }

    // ── run lifecycle ─────────────────────────────────────────────────────────

    @PostMapping("/runs")
    public Run createRun(@RequestBody RunRequest request) {
        return runService.createRun(request);
    }

    @PostMapping("/runs/{id}/start")
    public ResponseEntity<Map<String, String>> startRun(
        @PathVariable String id,
        @RequestParam(required = false, defaultValue = "false") boolean confirm
    ) {
        if (!confirm) return ResponseEntity.badRequest().body(Map.of("error", "Confirmation required"));
        runService.startRun(id);
        return ResponseEntity.ok(Map.of("status", "started"));
    }

    @PostMapping("/runs/{id}/stop")
    public ResponseEntity<Map<String, String>> stopRun(@PathVariable String id) {
        runService.stopRun(id);
        return ResponseEntity.ok(Map.of("status", "stopping"));
    }

    @DeleteMapping("/runs/{id}")
    public ResponseEntity<Void> deleteRun(@PathVariable String id) {
        runService.deleteRun(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/runs/{id}")
    public ResponseEntity<Run> getRun(@PathVariable String id) {
        Run run = runService.getRun(id);
        if (run == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(run);
    }

    @GetMapping("/runs/{id}/verdict")
    public ResponseEntity<Map<String, Object>> getVerdict(@PathVariable String id) {
        Map<String, Object> result = runService.getVerdict(id);
        if (result == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(result);
    }

    @PostMapping("/runs/{id}/verdict/what-if")
    public ResponseEntity<Map<String, Object>> whatIfVerdict(
        @PathVariable String id,
        @RequestBody WhatIfBody body
    ) {
        SloRules slo = SloRules.of(body.p95Ms, body.p99Ms, body.maxErrorRate, body.minThroughput,
            body.minRequests != null ? body.minRequests : 50);
        Map<String, Object> result = runService.whatIfVerdict(id, slo);
        if (result == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(result);
    }

    @GetMapping("/runs/{id}/steps")
    public ResponseEntity<Map<String, Object>> getSteps(@PathVariable String id) {
        Map<String, Object> result = runService.getSteps(id);
        if (result == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(result);
    }

    @GetMapping("/runs/{id}/analysis")
    public ResponseEntity<Map<String, Object>> getAnalysis(@PathVariable String id) {
        Map<String, Object> analysis = reportService.getAnalysisLegacy(id);
        if (analysis == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(analysis);
    }

    @GetMapping("/runs/{id}/report")
    public ResponseEntity<ReportModel> getReport(@PathVariable String id) {
        ReportModel report = reportService.getReport(id);
        return ResponseEntity.ok(report);
    }

    @GetMapping(value = "/runs/{id}/report.html", produces = "text/html;charset=UTF-8")
    public ResponseEntity<String> getReportHtml(
        @PathVariable String id,
        @RequestParam(defaultValue = "false") boolean download
    ) {
        String html = reportService.getReportHtml(id);
        HttpHeaders headers = new HttpHeaders();
        if (download) {
            headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=\"report-" + id + ".html\"");
        }
        return ResponseEntity.ok().headers(headers)
            .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
            .body(html);
    }

    @GetMapping(value = "/runs/{id}/report.md")
    public ResponseEntity<String> getReportMd(@PathVariable String id) {
        String md = reportService.getReportMd(id);
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType("text/markdown; charset=UTF-8"))
            .body(md);
    }

    // ── samples ───────────────────────────────────────────────────────────────

    @GetMapping("/runs/{id}/samples")
    public ResponseEntity<Map<String, Object>> getSamples(@PathVariable String id) {
        Map<String, Object> result = runService.getSamples(id);
        if (result == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(result);
    }

    @GetMapping(value = "/runs/{id}/samples.csv", produces = "text/csv")
    public ResponseEntity<String> getSamplesCsv(@PathVariable String id,
                                                HttpServletResponse response) {
        Run run = runService.getRun(id);
        if (run == null) return ResponseEntity.notFound().build();
        response.setHeader("Content-Disposition", "attachment; filename=\"run-" + id + ".csv\"");
        return ResponseEntity.ok(runService.getSamplesCsv(id));
    }

    // ── SSE stream ────────────────────────────────────────────────────────────

    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(
        @PathVariable String id,
        @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
        HttpServletResponse response
    ) {
        Run run = runService.getRun(id);
        if (run == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found");

        response.setHeader("Cache-Control",     "no-cache");
        response.setHeader("X-Accel-Buffering", "no");

        int fromId = -1;
        if (lastEventId != null && !lastEventId.isBlank()) {
            try { fromId = Integer.parseInt(lastEventId.trim()); } catch (NumberFormatException ignored) {}
        }

        // Finished run with no memory buffer → replay from DB
        if (isTerminal(run.getStatus()) && !eventBus.hasBuffer(id)) {
            return replayFromDb(id, run);
        }

        return eventBus.subscribe(id, run.getStatus(), fromId);
    }

    // ── patterns preview ──────────────────────────────────────────────────────

    @GetMapping("/patterns/preview")
    public ResponseEntity<List<Map<String, Object>>> patternPreview(
        @RequestParam String pattern,
        @RequestParam int users,
        @RequestParam int duration
    ) {
        if (users < 1 || users > 500 || duration < 1 || duration > 600)
            return ResponseEntity.badRequest().build();
        Pattern p = Pattern.fromValue(pattern);
        return ResponseEntity.ok(PatternScheduler.preview(p, users, duration));
    }

    // ── internals ─────────────────────────────────────────────────────────────

    private SseEmitter replayFromDb(String runId, Run run) {
        SseEmitter emitter = new SseEmitter(0L);
        List<RunSample> samples = sampleRepo.findByRunId(runId);
        int eventId = 0;
        for (RunSample s : samples) {
            try {
                emitter.send(SseEmitter.event()
                    .id(String.valueOf(eventId++))
                    .name("sample")
                    .data(mapper.writeValueAsString(runService.toSampleMap(s))));
            } catch (Exception e) { break; }
        }
        // Replay step events for step runs
        List<RunStep> steps = stepRepo.findByRunId(runId);
        for (RunStep step : steps) {
            try {
                emitter.send(SseEmitter.event()
                    .id(String.valueOf(eventId++))
                    .name("step")
                    .data(mapper.writeValueAsString(runService.toStepMap(step))));
            } catch (Exception e) { break; }
        }
        try {
            emitter.send(SseEmitter.event().id(String.valueOf(eventId++)).name("status")
                .data("{\"status\":\"" + run.getStatus().name() + "\"}"));
            emitter.send(SseEmitter.event().id(String.valueOf(eventId)).name("done")
                .data("{\"status\":\"" + run.getStatus().name() + "\"}"));
        } catch (Exception ignored) {}
        emitter.complete();
        return emitter;
    }

    private static boolean isTerminal(RunStatus status) {
        return status == RunStatus.COMPLETED || status == RunStatus.FAILED || status == RunStatus.CANCELLED;
    }

    static class WhatIfBody {
        public Double  p95Ms;
        public Double  p99Ms;
        public Double  maxErrorRate;
        public Double  minThroughput;
        public Integer minRequests;
    }
}
