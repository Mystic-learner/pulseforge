package com.pulseforge.controller;

import com.pulseforge.model.Pattern;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.service.RunService;
import com.pulseforge.worker.PatternScheduler;
import com.pulseforge.worker.RunEventBus;
import jakarta.servlet.http.HttpServletResponse;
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
    private final RunEventBus eventBus;

    public RunController(RunService runService, RunEventBus eventBus) {
        this.runService = runService;
        this.eventBus = eventBus;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/runs")
    public List<Run> getRuns() {
        return runService.getAllRuns();
    }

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

    @GetMapping("/runs/{id}")
    public ResponseEntity<Run> getRun(@PathVariable String id) {
        Run run = runService.getRun(id);
        if (run == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(run);
    }

    @GetMapping("/runs/{id}/analysis")
    public ResponseEntity<Map<String, Object>> getAnalysis(@PathVariable String id) {
        Map<String, Object> analysis = runService.getAnalysis(id);
        if (analysis == null) return ResponseEntity.notFound().build();
        return ResponseEntity.ok(analysis);
    }

    @GetMapping(value = "/runs/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(
        @PathVariable String id,
        @RequestHeader(value = "Last-Event-ID", required = false) String lastEventId,
        HttpServletResponse response
    ) {
        Run run = runService.getRun(id);
        if (run == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Run not found");

        response.setHeader("Cache-Control",      "no-cache");
        response.setHeader("X-Accel-Buffering",  "no");

        int fromId = -1;
        if (lastEventId != null && !lastEventId.isBlank()) {
            try { fromId = Integer.parseInt(lastEventId.trim()); } catch (NumberFormatException ignored) {}
        }
        return eventBus.subscribe(id, run.getStatus(), fromId);
    }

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
}
