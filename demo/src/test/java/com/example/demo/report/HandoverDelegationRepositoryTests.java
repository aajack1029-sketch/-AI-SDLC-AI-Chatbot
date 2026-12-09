package com.example.demo.report;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class HandoverDelegationRepositoryTests {

    private EmbeddedDatabase database;
    private HandoverDelegationRepository repository;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new HandoverDelegationRepository(database);
        jdbc = new JdbcTemplate(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void findsOnlyApprovedProjectsMatchingDelegateAuthorAndInclusiveDateRange() {
        insert("uid-1", "陳大明", "project-b", "2026-10-01", "2026-10-10", "APPROVED");
        insert("uid-1", "陳大明", "project-a", "2026-10-10", "2026-10-20", "APPROVED");
        insert("uid-1", "陳大明", "project-a", "2026-10-01", "2026-10-20", "APPROVED");
        insert("uid-1", "陳大明", "pending-project", "2026-10-01", "2026-10-20", "PENDING");
        insert("uid-2", "陳大明", "other-delegate", "2026-10-01", "2026-10-20", "APPROVED");
        insert("uid-1", "林小華", "other-author", "2026-10-01", "2026-10-20", "APPROVED");
        insert("uid-1", "陳大明", "expired-project", "2026-10-01", "2026-10-09", "APPROVED");

        assertThat(repository.findActiveDelegations("uid-1", "陳大明", LocalDate.parse("2026-10-10")))
                .containsExactly("project-a", "project-b");
    }

    @Test
    void bundledDelegationsAreProjectScopedInclusiveAndExpiredRecordsAreInactive() throws Exception {
        HandoverDelegationLoader loader = new HandoverDelegationLoader(repository);
        DailyReportSqlRepository reports = new DailyReportSqlRepository(database);

        loader.run();
        loader.run();
        new SupplementReportLoader(reports, true).run();

        assertThat(repository.findActiveDelegations(
                "KhpSSyXk6fMygmvtYKspxI5Fvwz1", "林小華", LocalDate.parse("2026-12-01")))
                .containsExactly("PRJ-SDLC-CORE");
        assertThat(repository.findActiveDelegations(
                "KhpSSyXk6fMygmvtYKspxI5Fvwz1", "林小華", LocalDate.parse("2026-12-31")))
                .containsExactly("PRJ-SDLC-CORE");
        assertThat(repository.findActiveDelegations(
                "KhpSSyXk6fMygmvtYKspxI5Fvwz1", "林小華", LocalDate.parse("2026-11-30")))
                .isEmpty();
        assertThat(repository.findActiveDelegations(
                "X8dZEok5sFYJpXPNJhuBG31Vw2y2", "林小華", LocalDate.parse("2026-12-09")))
                .isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM daily_reports
                WHERE author = ? AND project = ?
                """, Long.class, "林小華", "PRJ-SDLC-CORE")).isPositive();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM handover_delegations", Long.class)).isEqualTo(2);
    }

    @Test
    void delegatorCanRevokeTheirGrantAndItStopsMatchingImmediately() {
        insert("uid-revoke", "委託人", "project-a", "2026-10-01", "2026-10-20", "APPROVED");
        long delegationId = jdbc.queryForObject(
                "SELECT id FROM handover_delegations WHERE delegate_uid = ?",
                Long.class, "uid-revoke");

        assertThat(repository.findActiveDelegations("uid-revoke", "委託人", LocalDate.parse("2026-10-10")))
                .containsExactly("project-a");
        assertThat(repository.revoke(delegationId, "其他人")).isFalse();
        assertThat(repository.revoke(delegationId, "委託人")).isTrue();
        assertThat(repository.revoke(delegationId, "委託人")).isFalse();
        assertThat(repository.findActiveDelegations("uid-revoke", "委託人", LocalDate.parse("2026-10-10")))
                .isEmpty();
    }

    private void insert(
            String delegateUid, String delegatorAuthor, String projectId,
            String startDate, String endDate, String status) {
        jdbc.update("""
                INSERT INTO handover_delegations
                    (delegate_uid, delegator_author, project_id, start_date, end_date, status)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                delegateUid, delegatorAuthor, projectId, startDate, endDate, status);
    }
}
