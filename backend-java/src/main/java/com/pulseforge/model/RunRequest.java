package com.pulseforge.model;

import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.util.LinkedHashMap;
import java.util.Map;

public class RunRequest {
    private String name;
    private String url;
    private String method = "GET";
    private int users = 5;
    private int durationSeconds = 10;
    private String pattern = "BASELINE";
    @JsonDeserialize(using = HeadersDeserializer.class)
    private Map<String, String> headers = new LinkedHashMap<>();
    private String body = "";
    private int thinkTimeMs = 0;
    private StepPlan stepPlan;
    private boolean skipTlsVerification = false;

    public RunRequest() {}

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getUrl() { return url; }
    public void setUrl(String url) { this.url = url; }

    public String getMethod() { return method; }
    public void setMethod(String method) { this.method = method; }

    public int getUsers() { return users; }
    public void setUsers(int users) { this.users = users; }

    public int getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(int durationSeconds) { this.durationSeconds = durationSeconds; }

    public String getPattern() { return pattern; }
    public void setPattern(String pattern) { this.pattern = pattern; }

    public Map<String, String> getHeaders() { return headers; }
    public void setHeaders(Map<String, String> headers) {
        this.headers = headers == null ? new LinkedHashMap<>() : headers;
    }

    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }

    public int getThinkTimeMs() { return thinkTimeMs; }
    public void setThinkTimeMs(int thinkTimeMs) { this.thinkTimeMs = thinkTimeMs; }

    public StepPlan getStepPlan() { return stepPlan; }
    public void setStepPlan(StepPlan stepPlan) { this.stepPlan = stepPlan; }

    public boolean isSkipTlsVerification() { return skipTlsVerification; }
    public void setSkipTlsVerification(boolean skipTlsVerification) { this.skipTlsVerification = skipTlsVerification; }

    // ── SLO attachment (input-only, not persisted as request fields) ──────────
    // Either sloProfileId OR the custom slo* fields, not both.
    private String sloProfileId;
    private Double sloP95Ms;
    private Double sloP99Ms;
    private Double sloMaxErrorRate;
    private Double sloMinThroughput;
    private Integer sloMinRequests;

    public String getSloProfileId() { return sloProfileId; }
    public void setSloProfileId(String sloProfileId) { this.sloProfileId = sloProfileId; }

    public Double getSloP95Ms() { return sloP95Ms; }
    public void setSloP95Ms(Double sloP95Ms) { this.sloP95Ms = sloP95Ms; }

    public Double getSloP99Ms() { return sloP99Ms; }
    public void setSloP99Ms(Double sloP99Ms) { this.sloP99Ms = sloP99Ms; }

    public Double getSloMaxErrorRate() { return sloMaxErrorRate; }
    public void setSloMaxErrorRate(Double sloMaxErrorRate) { this.sloMaxErrorRate = sloMaxErrorRate; }

    public Double getSloMinThroughput() { return sloMinThroughput; }
    public void setSloMinThroughput(Double sloMinThroughput) { this.sloMinThroughput = sloMinThroughput; }

    public Integer getSloMinRequests() { return sloMinRequests; }
    public void setSloMinRequests(Integer sloMinRequests) { this.sloMinRequests = sloMinRequests; }

    public boolean hasSloFields() {
        return sloProfileId != null || sloP95Ms != null || sloP99Ms != null
            || sloMaxErrorRate != null || sloMinThroughput != null || sloMinRequests != null;
    }
}
