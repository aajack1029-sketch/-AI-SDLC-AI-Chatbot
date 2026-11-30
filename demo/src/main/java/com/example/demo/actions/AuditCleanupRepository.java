package com.example.demo.actions;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;

/** 操作紀錄清理請求 (Step 5a-3)。同一時間最多一筆 PENDING。 */
@Repository
public class AuditCleanupRepository {

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    public record Request(long id, LocalDateTime cutoffAt, int recordCount, String status,
                          LocalDateTime createdAt, LocalDateTime decidedAt, String decidedBy, int deletedCount) {}

    private static final String COLUMNS =
            "id, cutoff_at, record_count, status, created_at, decided_at, decided_by, deleted_count";

    private final JdbcClient jdbc;

    public AuditCleanupRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public Request create(LocalDateTime cutoffAt, int recordCount, LocalDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO audit_cleanup_requests (cutoff_at, record_count, status, created_at)
                VALUES (:cutoff, :count, 'PENDING', :now)
                """)
                .param("cutoff", Timestamp.valueOf(cutoffAt))
                .param("count", recordCount)
                .param("now", Timestamp.valueOf(now))
                .update(keys, "id");
        return findById(keys.getKey().longValue()).orElseThrow();
    }

    public Optional<Request> findPending() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM audit_cleanup_requests WHERE status = 'PENDING' ORDER BY id DESC LIMIT 1")
                .query(AuditCleanupRepository::map).optional();
    }

    public Optional<Request> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM audit_cleanup_requests WHERE id = :id")
                .param("id", id).query(AuditCleanupRepository::map).optional();
    }

    /** 重新計算尚未決定的請求 (截止時間與筆數)。 */
    public void refreshPending(long id, LocalDateTime cutoffAt, int recordCount) {
        jdbc.sql("""
                UPDATE audit_cleanup_requests SET cutoff_at = :cutoff, record_count = :count
                WHERE id = :id AND status = 'PENDING'
                """)
                .param("cutoff", Timestamp.valueOf(cutoffAt))
                .param("count", recordCount)
                .param("id", id)
                .update();
    }

    /** 只有仍是 PENDING 的請求可以決定；回傳是否真的更新到。 */
    public boolean decide(long id, String status, String decidedBy, int deletedCount, LocalDateTime now) {
        return jdbc.sql("""
                UPDATE audit_cleanup_requests
                SET status = :status, decided_by = :by, decided_at = :now, deleted_count = :deleted
                WHERE id = :id AND status = 'PENDING'
                """)
                .param("status", status)
                .param("by", decidedBy)
                .param("now", Timestamp.valueOf(now))
                .param("deleted", deletedCount)
                .param("id", id)
                .update() > 0;
    }

    private static Request map(ResultSet rs, int rowNum) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        return new Request(rs.getLong("id"), rs.getTimestamp("cutoff_at").toLocalDateTime(),
                rs.getInt("record_count"), rs.getString("status"),
                rs.getTimestamp("created_at").toLocalDateTime(),
                decidedAt == null ? null : decidedAt.toLocalDateTime(),
                rs.getString("decided_by"), rs.getInt("deleted_count"));
    }
}
