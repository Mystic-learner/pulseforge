package com.pulseforge.controller;

import com.pulseforge.model.CompareResult;
import com.pulseforge.model.CompareThresholds;
import com.pulseforge.model.Run;
import com.pulseforge.service.CompareService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class CompareController {

    private final CompareService compareService;

    public CompareController(CompareService compareService) {
        this.compareService = compareService;
    }

    @GetMapping("/compare")
    public ResponseEntity<?> compare(
        @RequestParam String baseline,
        @RequestParam String current,
        @RequestParam(defaultValue = "10.0")  double  latencyPct,
        @RequestParam(defaultValue = "5.0")   double  latencyAbsMs,
        @RequestParam(defaultValue = "0.5")   double  errorRatePp,
        @RequestParam(defaultValue = "100")   int     minRequests,
        @RequestParam(defaultValue = "false") boolean includeThroughput
    ) {
        ResponseEntity<?> err = validateThresholds(latencyPct, latencyAbsMs, errorRatePp, minRequests);
        if (err != null) return err;

        CompareThresholds thresholds = new CompareThresholds(
            latencyPct, latencyAbsMs, errorRatePp, minRequests, includeThroughput);
        return ResponseEntity.ok(compareService.compare(baseline, current, thresholds));
    }

    @GetMapping("/compare/baseline")
    public ResponseEntity<?> compareWithBaseline(
        @RequestParam String current,
        @RequestParam(defaultValue = "10.0")  double  latencyPct,
        @RequestParam(defaultValue = "5.0")   double  latencyAbsMs,
        @RequestParam(defaultValue = "0.5")   double  errorRatePp,
        @RequestParam(defaultValue = "100")   int     minRequests,
        @RequestParam(defaultValue = "false") boolean includeThroughput
    ) {
        ResponseEntity<?> err = validateThresholds(latencyPct, latencyAbsMs, errorRatePp, minRequests);
        if (err != null) return err;

        CompareThresholds thresholds = new CompareThresholds(
            latencyPct, latencyAbsMs, errorRatePp, minRequests, includeThroughput);
        return ResponseEntity.ok(compareService.compareWithBaseline(current, thresholds));
    }

    @PutMapping("/runs/{id}/baseline")
    public ResponseEntity<Map<String, Object>> setBaseline(@PathVariable String id) {
        compareService.setBaseline(id);
        return ResponseEntity.ok(Map.of("id", id, "isBaseline", true));
    }

    @DeleteMapping("/runs/{id}/baseline")
    public ResponseEntity<Void> clearBaseline(@PathVariable String id) {
        compareService.clearBaseline(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/runs/{id}/history")
    public ResponseEntity<List<Run>> getHistory(
        @PathVariable String id,
        @RequestParam(defaultValue = "20") int limit
    ) {
        return ResponseEntity.ok(compareService.getHistory(id, Math.min(limit, 100)));
    }

    private static ResponseEntity<?> validateThresholds(
        double latencyPct, double latencyAbsMs, double errorRatePp, int minRequests
    ) {
        if (latencyPct <= 0 || latencyPct > 100)
            return ResponseEntity.badRequest()
                .body(Map.of("error", "latencyPct must be between 0 and 100"));
        if (latencyAbsMs <= 0)
            return ResponseEntity.badRequest()
                .body(Map.of("error", "latencyAbsMs must be > 0"));
        if (errorRatePp <= 0 || errorRatePp > 100)
            return ResponseEntity.badRequest()
                .body(Map.of("error", "errorRatePp must be between 0 and 100"));
        if (minRequests < 1 || minRequests > 10000)
            return ResponseEntity.badRequest()
                .body(Map.of("error", "minRequests must be between 1 and 10000"));
        return null;
    }
}
