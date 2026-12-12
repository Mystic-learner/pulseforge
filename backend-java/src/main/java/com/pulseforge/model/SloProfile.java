package com.pulseforge.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public class SloProfile {
    private String id;
    private String name;
    private Double p95Ms;
    private Double p99Ms;
    private Double maxErrorRate;
    private Double minThroughput;
    private int minRequests = 50;
    @JsonProperty("isDefault")
    private boolean defaultProfile;
    private Instant createdAt;
    private Instant updatedAt;

    public SloProfile() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public Double getP95Ms() { return p95Ms; }
    public void setP95Ms(Double p95Ms) { this.p95Ms = p95Ms; }

    public Double getP99Ms() { return p99Ms; }
    public void setP99Ms(Double p99Ms) { this.p99Ms = p99Ms; }

    public Double getMaxErrorRate() { return maxErrorRate; }
    public void setMaxErrorRate(Double maxErrorRate) { this.maxErrorRate = maxErrorRate; }

    public Double getMinThroughput() { return minThroughput; }
    public void setMinThroughput(Double minThroughput) { this.minThroughput = minThroughput; }

    public int getMinRequests() { return minRequests; }
    public void setMinRequests(int minRequests) { this.minRequests = minRequests; }

    @JsonProperty("isDefault")
    public boolean isDefaultProfile() { return defaultProfile; }
    public void setDefaultProfile(boolean defaultProfile) { this.defaultProfile = defaultProfile; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
