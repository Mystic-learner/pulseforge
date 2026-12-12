package com.pulseforge.controller;

import com.pulseforge.model.Run;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.model.SloProfile;
import com.pulseforge.model.SloRules;
import com.pulseforge.repository.RunRepository;
import com.pulseforge.repository.SloProfileRepository;
import com.pulseforge.worker.RunVerdictEvaluator;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/slo-profiles")
public class SloProfileController {
    private final SloProfileRepository profileRepo;
    private final RunRepository runRepo;

    public SloProfileController(SloProfileRepository profileRepo, RunRepository runRepo) {
        this.profileRepo = profileRepo;
        this.runRepo = runRepo;
    }

    @GetMapping
    public List<SloProfile> getAll() {
        return profileRepo.findAll();
    }

    @PostMapping
    public SloProfile create(@RequestBody SloProfileRequest body) {
        String name = validate(body, null);
        SloRules rules = SloRules.of(body.p95Ms, body.p99Ms, body.maxErrorRate, body.minThroughput,
            body.minRequests != null ? body.minRequests : 50);
        if (profileRepo.countAll() >= 50)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit: maximum 50 profiles");
        SloProfile p = build(null, name, rules, body.isDefault);
        profileRepo.insert(p);
        if (p.isDefaultProfile()) profileRepo.setDefault(p.getId());
        return profileRepo.findById(p.getId()).orElse(p);
    }

    @PutMapping("/{id}")
    public SloProfile update(@PathVariable String id, @RequestBody SloProfileRequest body) {
        SloProfile existing = profileRepo.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));
        String name = validate(body, id);
        SloRules rules = SloRules.of(body.p95Ms, body.p99Ms, body.maxErrorRate, body.minThroughput,
            body.minRequests != null ? body.minRequests : 50);
        existing.setName(name);
        existing.setP95Ms(rules.p95Ms());
        existing.setP99Ms(rules.p99Ms());
        existing.setMaxErrorRate(rules.maxErrorRate());
        existing.setMinThroughput(rules.minThroughput());
        existing.setMinRequests(rules.minRequests());
        existing.setUpdatedAt(Instant.now());
        profileRepo.update(existing);
        if (Boolean.TRUE.equals(body.isDefault)) profileRepo.setDefault(id);
        return profileRepo.findById(id).orElse(existing);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        if (profileRepo.findById(id).isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found");
        profileRepo.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/default")
    public ResponseEntity<Void> setDefault(@PathVariable String id) {
        if (profileRepo.findById(id).isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found");
        profileRepo.setDefault(id);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/{id}/preview")
    public ResponseEntity<List<Map<String, Object>>> preview(@PathVariable String id) {
        SloProfile profile = profileRepo.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));
        SloRules rules = new SloRules(profile.getP95Ms(), profile.getP99Ms(),
            profile.getMaxErrorRate(), profile.getMinThroughput(), profile.getMinRequests());
        List<Run> lastRuns = runRepo.findLastCompletedNonStep(5);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Run run : lastRuns) {
            RunVerdict v = RunVerdictEvaluator.evaluate(rules, run.getMetrics(), run.getStatus(),
                false, profile.getName());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("runId",   run.getId());
            entry.put("name",    run.getRequest().getName());
            entry.put("verdict", v.verdict());
            entry.put("reason",  v.reason());
            result.add(entry);
        }
        return ResponseEntity.ok(result);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private String validate(SloProfileRequest body, String excludeId) {
        if (body.name == null || body.name.isBlank() || body.name.trim().length() > 60)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "name: must be 1-60 characters");
        String name = body.name.trim();
        if (profileRepo.nameExistsExcluding(name, excludeId))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "name: already exists (case-insensitive)");
        return name;
    }

    private SloProfile build(String id, String name, SloRules rules, Boolean isDefault) {
        SloProfile p = new SloProfile();
        p.setId(id != null ? id : "slo-" + UUID.randomUUID());
        p.setName(name);
        p.setP95Ms(rules.p95Ms());
        p.setP99Ms(rules.p99Ms());
        p.setMaxErrorRate(rules.maxErrorRate());
        p.setMinThroughput(rules.minThroughput());
        p.setMinRequests(rules.minRequests());
        p.setDefaultProfile(Boolean.TRUE.equals(isDefault));
        p.setCreatedAt(Instant.now());
        p.setUpdatedAt(Instant.now());
        return p;
    }

    public static class SloProfileRequest {
        public String  name;
        public Double  p95Ms;
        public Double  p99Ms;
        public Double  maxErrorRate;
        public Double  minThroughput;
        public Integer minRequests;
        public Boolean isDefault;
    }
}
