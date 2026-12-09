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
import java.util.Set;

/** 新人的到職日、Mentor 與已完成步驟。以登入帳號 (email，小寫) 為鍵。 */
@Repository
public class OnboardingRepository {

    public record Profile(String email, LocalDate startDate, String mentor, String firebaseUid, String author) {
        public Profile(String email, LocalDate startDate, String mentor) {
            this(email, startDate, mentor, null, null);
        }
    }

    private final JdbcClient jdbc;

    public OnboardingRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    public Optional<Profile> findProfile(String email) {
        return jdbc.sql("SELECT email, start_date, mentor, firebase_uid, author "
                        + "FROM onboarding_profiles WHERE email = :email")
                .param("email", normalize(email))
                .query((rs, rowNum) -> new Profile(
                        rs.getString("email"),
                        rs.getDate("start_date").toLocalDate(),
                        rs.getString("mentor"),
                        rs.getString("firebase_uid"),
                        rs.getString("author")))
                .optional();
    }

    /** 已有資料就直接回傳，不會覆寫到職日或 Mentor。 */
    @Transactional
    public Profile createProfileIfAbsent(String email, LocalDate startDate, String mentor) {
        return createProfileIfAbsent(email, startDate, mentor, null, null);
    }

    @Transactional
    public Profile createProfileIfAbsent(
            String email, LocalDate startDate, String mentor, String firebaseUid, String author) {
        String key = normalize(email);
        Optional<Profile> existing = findProfile(key);
        if (existing.isPresent()) {
            return existing.get();
        }
        jdbc.sql("INSERT INTO onboarding_profiles "
                        + "(email, start_date, mentor, firebase_uid, author) "
                        + "VALUES (:email, :startDate, :mentor, :firebaseUid, :author)")
                .param("email", key)
                .param("startDate", Date.valueOf(startDate))
                .param("mentor", mentor)
                .param("firebaseUid", firebaseUid)
                .param("author", author)
                .update();
        return new Profile(key, startDate, mentor, firebaseUid, author);
    }

    /** 改到職日 (主管核准後)；回傳是否有這個帳號。 */
    public boolean updateStartDate(String email, LocalDate startDate) {
        return jdbc.sql("UPDATE onboarding_profiles SET start_date = :startDate WHERE email = :email")
                .param("startDate", Date.valueOf(startDate))
                .param("email", normalize(email))
                .update() > 0;
    }

    public Set<Integer> completedSteps(String email) {
        return jdbc.sql("SELECT step_id FROM onboarding_step_progress WHERE email = :email")
                .param("email", normalize(email))
                .query(Integer.class)
                .set();
    }

    /** 標記完成；已經完成過則回傳 false (不重複寫入)。 */
    @Transactional
    public boolean markCompleted(String email, int stepId, LocalDateTime completedAt) {
        String key = normalize(email);
        Long existing = jdbc.sql(
                        "SELECT COUNT(*) FROM onboarding_step_progress WHERE email = :email AND step_id = :step")
                .param("email", key)
                .param("step", stepId)
                .query(Long.class)
                .single();
        if (existing != null && existing > 0) {
            return false;
        }
        jdbc.sql("INSERT INTO onboarding_step_progress (email, step_id, completed_at) "
                        + "VALUES (:email, :step, :at)")
                .param("email", key)
                .param("step", stepId)
                .param("at", Timestamp.valueOf(completedAt))
                .update();
        return true;
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
