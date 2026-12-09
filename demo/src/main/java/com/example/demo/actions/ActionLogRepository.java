package com.example.demo.actions;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/** 代理人操作稽核紀錄 (Step 4d)。只記「誰、在何時、要做什麼、結果如何」，不存密碼或完整對話。 */
@Repository
public class ActionLogRepository {

    public static final String PROPOSED = "PROPOSED";
    public static final String EXECUTED = "EXECUTED";
    public static final String CANCELLED = "CANCELLED";
    public static final String EXPIRED = "EXPIRED";
    public static final String FAILED = "FAILED";
    public static final String HANDOVER_READ = "HANDOVER_READ";

    static final int MAX_SUMMARY = 600;
    static final int MAX_REF = 200;

    public record Entry(long id, String actorEmail, String actorRole, String actionType, String summary,
                        String status, String resultRef, LocalDateTime createdAt, LocalDateTime updatedAt) {}

    private final JdbcClient jdbc;

    public ActionLogRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public long propose(String actorEmail, String actorRole, String actionType, String summary,
                        LocalDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO agent_action_logs
                    (actor_email, actor_role, action_type, summary, status, created_at, updated_at)
                VALUES (:email, :role, :type, :summary, :status, :now, :now)
                """)
                .param("email", actorEmail.trim().toLowerCase(Locale.ROOT))
                .param("role", actorRole == null ? "UNKNOWN" : actorRole)
                .param("type", actionType)
                .param("summary", cut(summary, MAX_SUMMARY))
                .param("status", PROPOSED)
                .param("now", Timestamp.valueOf(now))
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    /** 只有仍是 PROPOSED 的紀錄可以結案，已結案的不會被改寫。 */
    public boolean resolve(long id, String status, String resultRef, LocalDateTime now) {
        return jdbc.sql("""
                UPDATE agent_action_logs
                SET status = :status, result_ref = :ref, updated_at = :now
                WHERE id = :id AND status = 'PROPOSED'
                """)
                .param("status", status)
                .param("ref", cut(resultRef, MAX_REF))
                .param("now", Timestamp.valueOf(now))
                .param("id", id)
                .update() > 0;
    }

    /** actorEmail 為 null 時回傳全部 (主管用)；否則只回傳該帳號自己的。新的在前。 */
    public List<Entry> list(String actorEmail, int limit) {
        String where = actorEmail == null ? "" : "WHERE actor_email = :email ";
        JdbcClient.StatementSpec spec = jdbc.sql("""
                SELECT id, actor_email, actor_role, action_type, summary, status, result_ref, created_at, updated_at
                FROM agent_action_logs %sORDER BY id DESC LIMIT :limit
                """.formatted(where));
        if (actorEmail != null) {
            spec = spec.param("email", actorEmail.trim().toLowerCase(Locale.ROOT));
        }
        return spec.param("limit", limit)
                .query((rs, rowNum) -> new Entry(
                        rs.getLong("id"), rs.getString("actor_email"), rs.getString("actor_role"),
                        rs.getString("action_type"), rs.getString("summary"), rs.getString("status"),
                        rs.getString("result_ref"), rs.getTimestamp("created_at").toLocalDateTime(),
                        rs.getTimestamp("updated_at").toLocalDateTime()))
                .list();
    }

    /** 直接寫入一筆已完成的紀錄 (例如取消分享這種不需要確認的動作)。 */
    public long recordDone(String actorEmail, String actorRole, String actionType, String summary,
                           String status, String resultRef, LocalDateTime now) {
        long id = propose(actorEmail, actorRole, actionType, summary, now);
        resolve(id, status, resultRef, now);
        return id;
    }

    /** Records a successful delegated read with its exact identities and project scope. */
    public long recordHandoverRead(
            String delegateEmail, String delegateUid, String delegatorAuthor, String projectId,
            LocalDateTime queryTime) {
        String summary = "delegate_uid=%s; delegator_author=%s; project_id=%s"
                .formatted(delegateUid, delegatorAuthor, projectId);
        return recordDone(delegateEmail, "DEVELOPER", HANDOVER_READ, summary,
                EXECUTED, projectId, queryTime);
    }

    /** 主管看得到：自己的，加上「目前仍在分享期間」的員工的。managerEmail 可為 null。新的在前。 */
    public List<Entry> listVisibleToManager(String managerEmail, LocalDateTime now, int limit) {
        String shared = "actor_email IN (SELECT actor_email FROM agent_action_log_shares WHERE expires_at > :now)";
        String where = managerEmail == null ? shared : shared + " OR actor_email = :email";
        JdbcClient.StatementSpec spec = jdbc.sql("""
                SELECT id, actor_email, actor_role, action_type, summary, status, result_ref, created_at, updated_at
                FROM agent_action_logs WHERE %s ORDER BY id DESC LIMIT :limit
                """.formatted(where))
                .param("now", Timestamp.valueOf(now));
        if (managerEmail != null) {
            spec = spec.param("email", managerEmail.trim().toLowerCase(Locale.ROOT));
        }
        return spec.param("limit", limit)
                .query((rs, rowNum) -> new Entry(
                        rs.getLong("id"), rs.getString("actor_email"), rs.getString("actor_role"),
                        rs.getString("action_type"), rs.getString("summary"), rs.getString("status"),
                        rs.getString("result_ref"), rs.getTimestamp("created_at").toLocalDateTime(),
                        rs.getTimestamp("updated_at").toLocalDateTime()))
                .list();
    }

    /** 早於 cutoff 的紀錄筆數 (清理請求用)。 */
    public int countOlderThan(LocalDateTime cutoff) {
        return jdbc.sql("SELECT COUNT(*) FROM agent_action_logs WHERE created_at < :cutoff")
                .param("cutoff", Timestamp.valueOf(cutoff))
                .query(Integer.class).single();
    }

    /** 刪除早於 cutoff 的紀錄，回傳刪除筆數。只應該在主管確認清理請求後呼叫。 */
    public int deleteOlderThan(LocalDateTime cutoff) {
        return jdbc.sql("DELETE FROM agent_action_logs WHERE created_at < :cutoff")
                .param("cutoff", Timestamp.valueOf(cutoff))
                .update();
    }

    private static String cut(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}
