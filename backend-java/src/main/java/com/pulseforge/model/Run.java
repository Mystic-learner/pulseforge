package com.pulseforge.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

public class Run {
    private String id;
    private RunRequest request;
    private RunStatus status;
    private Metrics metrics;
    private Instant createdAt;
    private Instant startedAt;
    private Instant finishedAt;
    private String failureReason;
    private String resolvedUrl;
    private boolean samplesComplete = false;
    private SloRules slo;             // null when no SLO attached
    private String sloProfileName;    // null when no profile
    private String verdict;           // "PASS"/"FAIL"/"NO_DATA"/null — fast column for list queries
    @JsonIgnore
    private String verdictJson;       // serialized RunVerdict (without timeline) — not in API responses
    private boolean isBaseline = false;

    public Run() {}

    public Run(String id, RunRequest request, RunStatus status, Metrics metrics, Instant createdAt) {
        this.id = id;
        this.request = request;
        this.status = status;
        this.metrics = metrics;
        this.createdAt = createdAt;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public RunRequest getRequest() { return request; }
    public void setRequest(RunRequest request) { this.request = request; }

    public RunStatus getStatus() { return status; }
    public void setStatus(RunStatus status) { this.status = status; }

    public Metrics getMetrics() { return metrics; }
    public void setMetrics(Metrics metrics) { this.metrics = metrics; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }

    public Instant getFinishedAt() { return finishedAt; }
    public void setFinishedAt(Instant finishedAt) { this.finishedAt = finishedAt; }

    public String getFailureReason() { return failureReason; }
    public void setFailureReason(String failureReason) { this.failureReason = failureReason; }

    public String getResolvedUrl() { return resolvedUrl; }
    public void setResolvedUrl(String resolvedUrl) { this.resolvedUrl = resolvedUrl; }

    public boolean isSamplesComplete() { return samplesComplete; }
    public void setSamplesComplete(boolean samplesComplete) { this.samplesComplete = samplesComplete; }

    public SloRules getSlo() { return slo; }
    public void setSlo(SloRules slo) { this.slo = slo; }

    public String getSloProfileName() { return sloProfileName; }
    public void setSloProfileName(String sloProfileName) { this.sloProfileName = sloProfileName; }

    public String getVerdict() { return verdict; }
    public void setVerdict(String verdict) { this.verdict = verdict; }

    @JsonIgnore
    public String getVerdictJson() { return verdictJson; }
    public void setVerdictJson(String verdictJson) { this.verdictJson = verdictJson; }

    @JsonProperty("isBaseline")
    public boolean isBaseline() { return isBaseline; }
    public void setIsBaseline(boolean isBaseline) { this.isBaseline = isBaseline; }
}

