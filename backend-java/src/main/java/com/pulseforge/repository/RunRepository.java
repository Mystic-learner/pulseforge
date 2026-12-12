package com.pulseforge.repository;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pulseforge.model.Metrics;
import com.pulseforge.model.Run;
import com.pulseforge.model.RunRequest;
import com.pulseforge.model.RunStatus;
import com.pulseforge.model.RunVerdict;
import com.pulseforge.model.SloRules;
import com.pulseforge.model.StepPlan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class RunRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final RowMapper<Run> mapper = (rs, rowNum) -> {
        RunRequest request = new RunRequest();
        request.setName(rs.getString("name"));
        request.setUrl(rs.getString("url"));
        request.setMethod(rs.getString("method"));
        request.setUsers(rs.getInt("users"));
        request.setDurationSeconds(rs.getInt("duration_seconds"));
        request.setPattern(rs.getString("pattern"));
        request.setHeaders(readHeaders(rs.getString("headers_json")));
        request.setBody(rs.getString("body"));
        request.setThinkTimeMs(rs.getInt("think_time_ms"));
        request.setStepPlan(readStepPlan(rs.getString("step_plan_json")));
        // SLO snapshot (may be null for legacy / no-SLO runs)
        SloRules slo = null;
        try { slo = readSloRules(rs.getString("slo_json")); } catch (Exception ignored) {}
        Metrics metrics = new Metrics();
        metrics.setRequestCount(rs.getInt("request_count"));
        metrics.setSuccessCount(rs.getInt("success_count"));
        metrics.setErrorCount(rs.getInt("error_count"));
        metrics.setAvgLatencyMs(getNullableDouble(rs, "avg_latency_ms"));
        metrics.setP50Ms(getNullableDouble(rs, "p50_ms"));
        metrics.setP95Ms(getNullableDouble(rs, "p95_ms"));
        metrics.setP99Ms(getNullableDouble(rs, "p99_ms"));
        metrics.setThroughput(getNullableDouble(rs, "throughput"));
        metrics.setErrorRate(getNullableDouble(rs, "error_rate"));
        Run run = new Run();
        run.setId(rs.getString("id"));
        run.setRequest(request);
        run.setStatus(RunStatus.valueOf(rs.getString("status")));
        run.setMetrics(metrics);
        run.setResolvedUrl(rs.getString("resolved_url"));
        run.setSamplesComplete(rs.getBoolean("samples_complete"));
        Timestamp created  = rs.getTimestamp("created_at");
        run.setCreatedAt(created  == null ? null : created.toInstant());
        Timestamp started  = rs.getTimestamp("started_at");
        run.setStartedAt(started  == null ? null : started.toInstant());
        Timestamp finished = rs.getTimestamp("finished_at");
        run.setFinishedAt(finished == null ? null : finished.toInstant());
        run.setFailureReason(rs.getString("failure_reason"));
        run.setSlo(slo);
        try { run.setSloProfileName(rs.getString("slo_profile_name")); } catch (Exception ignored) {}
        try { run.setVerdict(rs.getString("verdict")); } catch (Exception ignored) {}
        try { run.setVerdictJson(rs.getString("verdict_json")); } catch (Exception ignored) {}
        try { run.setIsBaseline(rs.getBoolean("is_baseline")); } catch (Exception ignored) {}
        return run;
    };

    public RunRepository(JdbcTemplate jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    public void insert(Run run) {
        RunRequest request = run.getRequest();
        Metrics metrics = run.getMetrics() == null ? new Metrics() : run.getMetrics();
        jdbc.update(
            """
            INSERT INTO runs (
              id, name, url, method, users, duration_seconds, pattern, headers_json, body,
              think_time_ms, step_plan_json, status, samples_complete, created_at,
              request_count, success_count, error_count,
              avg_latency_ms, p50_ms, p95_ms, p99_ms, throughput, error_rate,
              slo_json, slo_profile_name, verdict, verdict_json
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """,
            run.getId(), request.getName(), request.getUrl(), request.getMethod(),
            request.getUsers(), request.getDurationSeconds(), request.getPattern(),
            writeHeaders(request.getHeaders()), request.getBody(), request.getThinkTimeMs(),
            writeStepPlan(request.getStepPlan()),
            run.getStatus().name(), false, Timestamp.from(run.getCreatedAt()),
            metrics.getRequestCount(), metrics.getSuccessCount(), metrics.getErrorCount(),
            metrics.getAvgLatencyMs(), metrics.getP50Ms(), metrics.getP95Ms(),
            metrics.getP99Ms(), metrics.getThroughput(), metrics.getErrorRate(),
            writeSloRules(run.getSlo()), run.getSloProfileName(), run.getVerdict(), null
        );
    }

    public void update(Run run) {
        Metrics metrics = run.getMetrics() == null ? new Metrics() : run.getMetrics();
        jdbc.update(
            """
            UPDATE runs SET
              status=?, started_at=?, finished_at=?, failure_reason=?, resolved_url=?,
              samples_complete=?,
              request_count=?, success_count=?, error_count=?,
              avg_latency_ms=?, p50_ms=?, p95_ms=?, p99_ms=?, throughput=?, error_rate=?,
                verdict=?, verdict_json=?
            WHERE id=?
            """,
            run.getStatus().name(),
            run.getStartedAt()  == null ? null : Timestamp.from(run.getStartedAt()),
            run.getFinishedAt() == null ? null : Timestamp.from(run.getFinishedAt()),
            run.getFailureReason(), run.getResolvedUrl(),
            run.isSamplesComplete(),
            metrics.getRequestCount(), metrics.getSuccessCount(), metrics.getErrorCount(),
            metrics.getAvgLatencyMs(), metrics.getP50Ms(), metrics.getP95Ms(),
            metrics.getP99Ms(), metrics.getThroughput(), metrics.getErrorRate(),
            run.getVerdict(), run.getVerdictJson(),
            run.getId()
        );
    }

    public int failOrphanedRuns(String reason) {
        return jdbc.update(
            "UPDATE runs SET status=?, failure_reason=?, finished_at=? WHERE status=?",
            RunStatus.FAILED.name(), reason,
            Timestamp.from(java.time.Instant.now()), RunStatus.RUNNING.name()
        );
        // samples_complete stays false (the default) — correct for interrupted runs
    }

    public Optional<Run> findById(String id) {
        List<Run> rows = jdbc.query("SELECT * FROM runs WHERE id = ?", mapper, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<Run> findAllNewestFirst() {
        return jdbc.query("SELECT * FROM runs ORDER BY created_at DESC", mapper);
    }

    public List<Run> findAllPaged(int limit, int offset) {
        return jdbc.query("SELECT * FROM runs ORDER BY created_at DESC LIMIT ? OFFSET ?", mapper, limit, offset);
    }

    /** Updates only the metric columns — does NOT touch status, timestamps, or other fields. */
    public void updateMetrics(String id, Metrics metrics) {
        jdbc.update(
            """
            UPDATE runs SET
              request_count=?, success_count=?, error_count=?,
              avg_latency_ms=?, p50_ms=?, p95_ms=?, p99_ms=?, throughput=?, error_rate=?
            WHERE id=?
            """,
            metrics.getRequestCount(), metrics.getSuccessCount(), metrics.getErrorCount(),
            metrics.getAvgLatencyMs(), metrics.getP50Ms(), metrics.getP95Ms(),
            metrics.getP99Ms(), metrics.getThroughput(), metrics.getErrorRate(),
            id
        );
    }

    public void deleteById(String id) {
        jdbc.update("DELETE FROM runs WHERE id = ?", id);
        // run_samples rows are removed by ON DELETE CASCADE
    }

    private String writeHeaders(Map<String, String> headers) {
        try { return objectMapper.writeValueAsString(headers == null ? Map.of() : headers); }
        catch (Exception ex) { return "{}"; }
    }

    private Map<String, String> readHeaders(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try { return objectMapper.readValue(json, new TypeReference<LinkedHashMap<String, String>>() {}); }
        catch (Exception ex) { return new LinkedHashMap<>(); }
    }

    private String writeStepPlan(StepPlan plan) {
        if (plan == null) return null;
        try { return objectMapper.writeValueAsString(plan); }
        catch (Exception ex) { return null; }
    }

    private StepPlan readStepPlan(String json) {
        if (json == null || json.isBlank()) return null;
        try { return objectMapper.readValue(json, StepPlan.class); }
        catch (Exception ex) { return null; }
    }

    private String writeSloRules(SloRules slo) {
        if (slo == null) return null;
        try { return objectMapper.writeValueAsString(slo); }
        catch (Exception ex) { return null; }
    }

    private SloRules readSloRules(String json) {
        if (json == null || json.isBlank()) return null;
        try { return objectMapper.readValue(json, SloRules.class); }
        catch (Exception ex) { return null; }
    }

    public String findVerdictJson(String id) {
        List<String> rows = jdbc.query(
            "SELECT verdict_json FROM runs WHERE id = ?",
            (rs, n) -> rs.getString("verdict_json"), id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public void setIsBaseline(String id, boolean value) {
        jdbc.update("UPDATE runs SET is_baseline = ? WHERE id = ?", value, id);
    }

    public List<Run> findAllBaselines() {
        return jdbc.query("SELECT * FROM runs WHERE is_baseline = true", mapper);
    }

    public List<Run> findCompletedNewestFirst(int limit) {
        return jdbc.query(
            "SELECT * FROM runs WHERE status = 'COMPLETED' ORDER BY created_at DESC LIMIT ?",
            mapper, limit);
    }

    public List<Run> findLastCompletedNonStep(int limit) {
        return jdbc.query(
            "SELECT * FROM runs WHERE status = 'COMPLETED' AND step_plan_json IS NULL " +
            "ORDER BY created_at DESC LIMIT ?",
            mapper, limit);
    }

    private static Double getNullableDouble(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }
}
