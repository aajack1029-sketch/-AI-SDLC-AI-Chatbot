package com.example.demo.alerts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 停滯提醒的儲存。狀態：OPEN、ACKNOWLEDGED、RESOLVED。 */
@Repository
public class AlertRepository {

    public static final String OPEN = "OPEN";
    public static final String ACKNOWLEDGED = "ACKNOWLEDGED";
    public static final String RESOLVED = "RESOLVED";

    public record Alert(
            long id, String author, String taskName, String message, int stagnantDays,
            LocalDate asOf, String status, LocalDateTime createdAt, LocalDateTime updatedAt) {}

    private static final String COLUMNS =
            "id, author, task_name, message, stagnant_days, as_of, status, created_at, updated_at";

    private final JdbcClient jdbc;

    public AlertRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public long create(String author, String taskName, String message, int stagnantDays,
                       LocalDate asOf, LocalDateTime now) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO analytics_alerts
                    (author, task_name, message, stagnant_days, as_of, status, created_at, updated_at)
                VALUES (:author, :task, :message, :days, :asOf, 'OPEN', :now, :now)
                """)
                .param("author", author)
                .param("task", taskName)
                .param("message", message)
                .param("days", stagnantDays)
                .param("asOf", Date.valueOf(asOf))
                .param("now", Timestamp.valueOf(now))
                .update(keys, "id");
        return keys.getKey().longValue();
    }

    /** 尚未解除的提醒 (OPEN 與 ACKNOWLEDGED)。 */
    public List<Alert> findUnresolved() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM analytics_alerts WHERE status <> 'RESOLVED' ORDER BY id")
                .query(AlertRepository::map).list();
    }

    /** @param author 為 null 表示全部；includeResolved 為 false 時不含已解除。 */
    public List<Alert> list(String author, boolean includeResolved) {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM analytics_alerts WHERE 1 = 1");
        if (author != null) {
            sql.append(" AND author = :author");
        }
        if (!includeResolved) {
            sql.append(" AND status <> 'RESOLVED'");
        }
        sql.append(" ORDER BY id DESC");
        JdbcClient.StatementSpec statement = jdbc.sql(sql.toString());
        if (author != null) {
            statement = statement.param("author", author);
        }
        return statement.query(AlertRepository::map).list();
    }

    public Optional<Alert> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM analytics_alerts WHERE id = :id")
                .param("id", id).query(AlertRepository::map).optional();
    }

    public void setStatus(long id, String status, LocalDateTime now) {
        jdbc.sql("UPDATE analytics_alerts SET status = :status, updated_at = :now WHERE id = :id")
                .param("status", status).param("now", Timestamp.valueOf(now)).param("id", id).update();
    }

    /** 仍在停滯的既有提醒：更新內容與天數，狀態不變 (已確認的不會被改回 OPEN)。 */
    public void refresh(long id, String message, int stagnantDays, LocalDate asOf, LocalDateTime now) {
        jdbc.sql("""
                UPDATE analytics_alerts SET message = :message, stagnant_days = :days,
                       as_of = :asOf, updated_at = :now WHERE id = :id
                """)
                .param("message", message).param("days", stagnantDays)
                .param("asOf", Date.valueOf(asOf)).param("now", Timestamp.valueOf(now)).param("id", id).update();
    }

    private static Alert map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new Alert(rs.getLong("id"), rs.getString("author"), rs.getString("task_name"),
                rs.getString("message"), rs.getInt("stagnant_days"), rs.getDate("as_of").toLocalDate(),
                rs.getString("status"), rs.getTimestamp("created_at").toLocalDateTime(),
                rs.getTimestamp("updated_at").toLocalDateTime());
    }
}
