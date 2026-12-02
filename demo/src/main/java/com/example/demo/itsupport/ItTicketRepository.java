package com.example.demo.itsupport;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;

/** IT 支援工單。只存放使用者明確確認後建立的工單。 */
@Repository
public class ItTicketRepository {

    public record Ticket(long id, String requesterEmail, String category, String summary,
                         String status, LocalDateTime createdAt) {
        /** 顯示用編號，例如 IT-0007。 */
        public String code() {
            return "IT-%04d".formatted(id);
        }
    }

    private final JdbcClient jdbc;

    public ItTicketRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public Ticket create(String requesterEmail, String category, String summary, LocalDateTime now) {
        String email = requesterEmail.trim().toLowerCase(Locale.ROOT);
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO it_support_tickets (requester_email, category, summary, status, created_at)
                VALUES (:email, :category, :summary, 'OPEN', :createdAt)
                """)
                .param("email", email)
                .param("category", category)
                .param("summary", summary)
                .param("createdAt", Timestamp.valueOf(now))
                .update(keys, "id");
        Number id = keys.getKey();
        return new Ticket(id.longValue(), email, category, summary, "OPEN", now);
    }

    /** 記下這張工單對應的 GitHub Issue 網址 (Step 5e)。 */
    public void attachIssueUrl(long id, String url) {
        jdbc.sql("UPDATE it_support_tickets SET github_issue_url = :url WHERE id = :id")
                .param("url", url)
                .param("id", id)
                .update();
    }

    public java.util.Optional<String> findIssueUrl(long id) {
        return jdbc.sql("SELECT github_issue_url FROM it_support_tickets WHERE id = :id")
                .param("id", id)
                .query(String.class)
                .optional();
    }

    public List<Ticket> findByRequester(String requesterEmail) {
        return jdbc.sql("""
                SELECT id, requester_email, category, summary, status, created_at
                FROM it_support_tickets WHERE requester_email = :email ORDER BY id DESC
                """)
                .param("email", requesterEmail.trim().toLowerCase(Locale.ROOT))
                .query((rs, rowNum) -> new Ticket(
                        rs.getLong("id"), rs.getString("requester_email"), rs.getString("category"),
                        rs.getString("summary"), rs.getString("status"),
                        rs.getTimestamp("created_at").toLocalDateTime()))
                .list();
    }
}
