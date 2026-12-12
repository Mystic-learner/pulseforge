package com.pulseforge.repository;

import com.pulseforge.model.RunSample;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class RunSampleRepository {
    private final JdbcTemplate jdbc;

    private final RowMapper<RunSample> mapper = (rs, n) -> new RunSample(
        rs.getString("run_id"),
        rs.getInt("elapsed_sec"),
        rs.getTimestamp("sampled_at").toInstant(),
        rs.getInt("active_users"),
        rs.getInt("requests"),
        rs.getInt("errors"),
        rs.getInt("errors_4xx"),
        rs.getInt("errors_5xx"),
        rs.getInt("errors_network"),
        getNullableDouble(rs, "avg_ms"),
        getNullableDouble(rs, "p50_ms"),
        getNullableDouble(rs, "p95_ms"),
        getNullableDouble(rs, "p99_ms"),
        getNullableDouble(rs, "max_ms")
    );

    public RunSampleRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insertBatch(List<RunSample> samples) {
        if (samples.isEmpty()) return;
        jdbc.batchUpdate(
            """
            INSERT INTO run_samples
              (run_id,elapsed_sec,sampled_at,active_users,requests,errors,
               errors_4xx,errors_5xx,errors_network,avg_ms,p50_ms,p95_ms,p99_ms,max_ms)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT (run_id, elapsed_sec) DO NOTHING
            """,
            samples,
            samples.size(),
            (ps, s) -> {
                ps.setString(1,  s.runId());
                ps.setInt(2,     s.elapsedSec());
                ps.setTimestamp(3, Timestamp.from(s.sampledAt()));
                ps.setInt(4,     s.activeUsers());
                ps.setInt(5,     s.requests());
                ps.setInt(6,     s.errors());
                ps.setInt(7,     s.errors4xx());
                ps.setInt(8,     s.errors5xx());
                ps.setInt(9,     s.errorsNetwork());
                setNullableDouble(ps, 10, s.avgMs());
                setNullableDouble(ps, 11, s.p50Ms());
                setNullableDouble(ps, 12, s.p95Ms());
                setNullableDouble(ps, 13, s.p99Ms());
                setNullableDouble(ps, 14, s.maxMs());
            }
        );
    }

    public List<RunSample> findByRunId(String runId) {
        return jdbc.query(
            "SELECT * FROM run_samples WHERE run_id = ? ORDER BY elapsed_sec",
            mapper, runId
        );
    }

    public void deleteByRunId(String runId) {
        jdbc.update("DELETE FROM run_samples WHERE run_id = ?", runId);
    }

    private static Double getNullableDouble(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static void setNullableDouble(java.sql.PreparedStatement ps, int idx, Double v) throws java.sql.SQLException {
        if (v == null) ps.setNull(idx, java.sql.Types.DOUBLE);
        else           ps.setDouble(idx, v);
    }
}
