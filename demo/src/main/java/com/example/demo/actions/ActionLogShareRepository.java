package com.example.demo.actions;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;

/** 員工把自己的操作紀錄分享給主管的授權 (Step 5a-2)。每位員工最多一筆，有期限，可隨時取消。 */
@Repository
public class ActionLogShareRepository {

    public record Share(String actorEmail, LocalDateTime sharedAt, LocalDateTime expiresAt) {}

    private final JdbcClient jdbc;

    public ActionLogShareRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    /** 建立或延長分享 (已有的授權會被新的期限取代)。 */
    public void share(String actorEmail, LocalDateTime now, LocalDateTime expiresAt) {
        String email = normalize(actorEmail);
        jdbc.sql("DELETE FROM agent_action_log_shares WHERE actor_email = :email")
                .param("email", email).update();
        jdbc.sql("""
                INSERT INTO agent_action_log_shares (actor_email, shared_at, expires_at)
                VALUES (:email, :sharedAt, :expiresAt)
                """)
                .param("email", email)
                .param("sharedAt", Timestamp.valueOf(now))
                .param("expiresAt", Timestamp.valueOf(expiresAt))
                .update();
    }

    /** @return 是否真的有一筆分享被取消 */
    public boolean revoke(String actorEmail) {
        return jdbc.sql("DELETE FROM agent_action_log_shares WHERE actor_email = :email")
                .param("email", normalize(actorEmail)).update() > 0;
    }

    /** 目前仍有效 (尚未到期) 的分享。 */
    public Optional<Share> findActive(String actorEmail, LocalDateTime now) {
        return jdbc.sql("""
                SELECT actor_email, shared_at, expires_at FROM agent_action_log_shares
                WHERE actor_email = :email AND expires_at > :now
                """)
                .param("email", normalize(actorEmail))
                .param("now", Timestamp.valueOf(now))
                .query((rs, rowNum) -> new Share(rs.getString("actor_email"),
                        rs.getTimestamp("shared_at").toLocalDateTime(),
                        rs.getTimestamp("expires_at").toLocalDateTime()))
                .optional();
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
