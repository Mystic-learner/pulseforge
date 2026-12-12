package com.pulseforge.repository;

import com.pulseforge.model.RunStep;
import com.pulseforge.model.StepVerdict;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class RunStepRepository {
    private final JdbcTemplate jdbc;

    private final RowMapper<RunStep> mapper = (rs, n) -> new RunStep(
        rs.getString("run_id"),
        rs.getInt("step_index"),
        rs.getInt("users"),
        StepVerdict.Verdict.valueOf(rs.getString("verdict")),
        rs.getString("machine_reason"),
        rs.getString("human_reason"),
        rs.getInt("requests"),
        getNullableDouble(rs, "p95_ms"),
        getNullableDouble(rs, "error_rate"),
        rs.getTimestamp("measured_at").toInstant()
    );

    public RunStepRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(RunStep step) {
        jdbc.update(
            """
            INSERT INTO run_steps
              (run_id, step_index, users, verdict, machine_reason, human_reason,
               requests, p95_ms, error_rate, measured_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            step.runId(),
            step.stepIndex(),
            step.users(),
            step.verdict().name(),
            step.machineReason(),
            step.humanReason(),
            step.requests(),
            step.p95Ms(),
            step.errorRate(),
            Timestamp.from(step.measuredAt())
        );
    }

    public List<RunStep> findByRunId(String runId) {
        return jdbc.query(
            "SELECT * FROM run_steps WHERE run_id = ? ORDER BY step_index",
            mapper, runId
        );
    }

    public void deleteByRunId(String runId) {
        jdbc.update("DELETE FROM run_steps WHERE run_id = ?", runId);
    }

    private static Double getNullableDouble(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }
}
