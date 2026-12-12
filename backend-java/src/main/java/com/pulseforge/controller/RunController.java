package com.pulseforge.controller;

import com.pulseforge.model.Pattern;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.service.RunService;
import com.pulseforge.worker.PatternScheduler;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class RunController {
    private final RunService runService;

    public RunController(RunService runService) {
        this.runService = runService;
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
        if (!confirm) {
            return ResponseEntity.badRequest().body(Map.of("error", "Confirmation required"));
        }
        runService.startRun(id);
        return ResponseEntity.ok(Map.of("status", "started"));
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

    @GetMapping("/patterns/preview")
    public ResponseEntity<List<Map<String, Object>>> patternPreview(
        @RequestParam String pattern,
        @RequestParam int users,
        @RequestParam int duration
    ) {
        if (users < 1 || users > 500) {
            return ResponseEntity.badRequest().build();
        }
        if (duration < 1 || duration > 600) {
            return ResponseEntity.badRequest().build();
        }
        Pattern p = Pattern.fromValue(pattern);
        return ResponseEntity.ok(PatternScheduler.preview(p, users, duration));
    }
}
