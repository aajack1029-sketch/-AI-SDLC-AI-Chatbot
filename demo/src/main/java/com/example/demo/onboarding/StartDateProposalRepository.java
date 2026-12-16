package com.example.demo.onboarding;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

/** 新人到職日提案 (Step 5c)。每個帳號只會有一筆提案 (第一次使用導引時由 agent 提出)。 */
@Repository
public class StartDateProposalRepository {

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";

    public record Proposal(long id, String email, LocalDate proposedDate, String status,
                           LocalDateTime proposedAt, String decidedBy, LocalDateTime decidedAt,
                           LocalDate finalDate) {}

    private static final String COLUMNS =
            "id, email, proposed_date, status, proposed_at, decided_by, decided_at, final_date";

    private final JdbcClient jdbc;

    public StartDateProposalRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    /** 這個帳號還沒有任何提案才新增；回傳是否真的新增。 */
    @Transactional
    public boolean proposeIfAbsent(String email, LocalDate proposedDate, LocalDateTime now) {
        String key = normalize(email);
        if (findByEmail(key).isPresent()) {
            return false;
        }
        jdbc.sql("""
                INSERT INTO onboarding_start_proposals (email, proposed_date, status, proposed_at)
                VALUES (:email, :date, 'PENDING', :now)
                """)
                .param("email", key)
                .param("date", Date.valueOf(proposedDate))
                .param("now", Timestamp.valueOf(now))
                .update();
        return true;
    }

    public Optional<Proposal> findByEmail(String email) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM onboarding_start_proposals WHERE email = :email "
                        + "ORDER BY id DESC LIMIT 1")
                .param("email", normalize(email))
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    public Optional<Proposal> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM onboarding_start_proposals WHERE id = :id")
                .param("id", id)
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    /** 等待核准的提案，最早提出的在前。 */
    public Optional<Proposal> oldestPending() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM onboarding_start_proposals WHERE status = 'PENDING' "
                        + "ORDER BY proposed_at, id LIMIT 1")
                .query((rs, rowNum) -> map(rs))
                .optional();
    }

    /** 等待核准的提案 (最早提出的在前)，最多 limit 筆；給待辦中心使用。 */
    public java.util.List<Proposal> listPending(int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM onboarding_start_proposals WHERE status = 'PENDING' "
                        + "ORDER BY proposed_at, id LIMIT :limit")
                .param("limit", Math.max(1, limit))
                .query((rs, rowNum) -> map(rs))
                .list();
    }

    public int countPending() {
        return jdbc.sql("SELECT COUNT(*) FROM onboarding_start_proposals WHERE status = 'PENDING'")
                .query(Integer.class).single();
    }

    /** 只有仍是 PENDING 的提案可以決定，已決定的不會被改寫。 */
    public boolean decide(long id, String status, String decidedBy, LocalDate finalDate, LocalDateTime now) {
        return jdbc.sql("""
                UPDATE onboarding_start_proposals
                SET status = :status, decided_by = :by, decided_at = :now, final_date = :finalDate
                WHERE id = :id AND status = 'PENDING'
                """)
                .param("status", status)
                .param("by", normalize(decidedBy))
                .param("now", Timestamp.valueOf(now))
                .param("finalDate", finalDate == null ? null : Date.valueOf(finalDate))
                .param("id", id)
                .update() > 0;
    }

    private static Proposal map(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        Date finalDate = rs.getDate("final_date");
        return new Proposal(
                rs.getLong("id"),
                rs.getString("email"),
                rs.getDate("proposed_date").toLocalDate(),
                rs.getString("status"),
                rs.getTimestamp("proposed_at").toLocalDateTime(),
                rs.getString("decided_by"),
                decidedAt == null ? null : decidedAt.toLocalDateTime(),
                finalDate == null ? null : finalDate.toLocalDate());
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
