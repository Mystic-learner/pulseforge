package com.pulseforge.repository;

import com.pulseforge.model.SloProfile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

@Repository
public class SloProfileRepository {
    private final JdbcTemplate jdbc;

    private final RowMapper<SloProfile> mapper = (rs, n) -> {
        SloProfile p = new SloProfile();
        p.setId(rs.getString("id"));
        p.setName(rs.getString("name"));
        p.setP95Ms(nullable(rs, "p95_ms"));
        p.setP99Ms(nullable(rs, "p99_ms"));
        p.setMaxErrorRate(nullable(rs, "max_error_rate"));
        p.setMinThroughput(nullable(rs, "min_throughput"));
        p.setMinRequests(rs.getInt("min_requests"));
        p.setDefaultProfile(rs.getBoolean("is_default"));
        p.setCreatedAt(rs.getTimestamp("created_at").toInstant());
        p.setUpdatedAt(rs.getTimestamp("updated_at").toInstant());
        return p;
    };

    public SloProfileRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void insert(SloProfile p) {
        jdbc.update(
            "INSERT INTO slo_profiles (id,name,p95_ms,p99_ms,max_error_rate,min_throughput," +
            "min_requests,is_default,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?)",
            p.getId(), p.getName(), p.getP95Ms(), p.getP99Ms(),
            p.getMaxErrorRate(), p.getMinThroughput(),
            p.getMinRequests(), p.isDefaultProfile(),
            Timestamp.from(p.getCreatedAt()), Timestamp.from(p.getUpdatedAt())
        );
    }

    public void update(SloProfile p) {
        jdbc.update(
            "UPDATE slo_profiles SET name=?,p95_ms=?,p99_ms=?,max_error_rate=?,min_throughput=?," +
            "min_requests=?,is_default=?,updated_at=? WHERE id=?",
            p.getName(), p.getP95Ms(), p.getP99Ms(),
            p.getMaxErrorRate(), p.getMinThroughput(),
            p.getMinRequests(), p.isDefaultProfile(),
            Timestamp.from(p.getUpdatedAt()), p.getId()
        );
    }

    public Optional<SloProfile> findById(String id) {
        List<SloProfile> rows = jdbc.query(
            "SELECT * FROM slo_profiles WHERE id = ?", mapper, id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<SloProfile> findAll() {
        return jdbc.query("SELECT * FROM slo_profiles ORDER BY created_at DESC", mapper);
    }

    public Optional<SloProfile> findDefault() {
        List<SloProfile> rows = jdbc.query(
            "SELECT * FROM slo_profiles WHERE is_default = true LIMIT 1", mapper);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public int countAll() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM slo_profiles", Integer.class);
        return n != null ? n : 0;
    }

    public boolean nameExistsExcluding(String name, String excludeId) {
        String exc = excludeId != null ? excludeId : "";
        Integer n = jdbc.queryForObject(
            "SELECT COUNT(*) FROM slo_profiles WHERE LOWER(name) = LOWER(?) AND id != ?",
            Integer.class, name, exc);
        return n != null && n > 0;
    }

    @Transactional
    public void setDefault(String id) {
        jdbc.update("UPDATE slo_profiles SET is_default = false WHERE is_default = true");
        jdbc.update("UPDATE slo_profiles SET is_default = true WHERE id = ?", id);
    }

    public void deleteById(String id) {
        jdbc.update("DELETE FROM slo_profiles WHERE id = ?", id);
    }

    private static Double nullable(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }
}
