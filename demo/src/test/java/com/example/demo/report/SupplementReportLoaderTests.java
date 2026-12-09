package com.example.demo.report;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class SupplementReportLoaderTests {

    private EmbeddedDatabase database;
    private DailyReportSqlRepository repository;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new DailyReportSqlRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void bundledSimulatedCompanyDataLoadsAndIsMarkedAsSimulatedAndIdempotent() throws Exception {
        SupplementReportLoader loader = new SupplementReportLoader(repository, true);

        loader.run();
        loader.run();

        assertThat(repository.countReports()).isEqualTo(162);
        assertThat(repository.countTasks()).isEqualTo(329);
        assertThat(repository.findAuthors()).containsExactlyInAnyOrder("陳大明", "林小華", "張威廉", "黃雅婷", "李哲宇");
        try (var connection = database.getConnection();
                var rows = connection.createStatement().executeQuery(
                        "SELECT COUNT(*) FROM daily_reports WHERE project NOT IN "
                                + "('PRJ-SDLC-CORE','PRJ-SEC-AUDIT','PRJ-INFRA-OPS','PRJ-ANALYTICS')")) {
            rows.next();
            assertThat(rows.getInt(1)).isZero();
        }
        try (var connection = database.getConnection();
                var rows = connection.createStatement().executeQuery(
                        "SELECT author_uid, project FROM daily_reports "
                                + "WHERE report_id = 'REP-SC-20261209-01'")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("author_uid")).isEqualTo("X8dZEok5sFYJpXPNJhuBG31Vw2y2");
            assertThat(rows.getString("project")).isEqualTo("PRJ-INFRA-OPS");
        }
    }

    @Test
    void rejectsLegacyRecordsMissingTheCanonicalProjectAndIdentityFields() throws Exception {
        String legacy = """
                [{"report_id":"R1","date":"2026-11-20","author":"甲","role":"工程師",
                  "role_access":"DEVELOPER","project":"舊專案","tasks":[
                    {"task_name":"舊任務","progress_percent":40,"priority":"MEDIUM","blocked":false}]}]
                """;
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new SupplementReportLoader(repository, true)
                        .load(new ByteArrayInputStream(legacy.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("author_uid");
        assertThat(repository.countReports()).isZero();
    }

    @Test
    void aMissingResourceIsSkippedWithoutFailing() throws Exception {
        new SupplementReportLoader(repository, true, "/Data/does_not_exist.json").run();

        assertThat(repository.countReports()).isZero();
    }

    @Test
    void disabledLoaderDoesNothing() throws Exception {
        new SupplementReportLoader(repository, false).run();

        assertThat(repository.countReports()).isZero();
    }

    @Test
    void rejectsIncompleteTaskRecordsRatherThanSilentlyInventingStatistics() throws Exception {
        String json = """
                [{"report_id":"R1","date":"2026-11-20","author_uid":"uid-1","author":"甲","role":"工程師",
                  "role_access":"DEVELOPER","project_id":"PRJ-SDLC-CORE","project":"核心專案",
                  "tasks":[{"task_name":"做某件事","progress_percent":40,"priority":"HIGH",
                            "blocked":true,"blocker_note":"等人"},
                           {"task_name":"另一件事","progress_percent":20}]}]
                """;

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                new SupplementReportLoader(repository, true)
                        .load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("priority");
        assertThat(repository.countReports()).isZero();
    }
}
