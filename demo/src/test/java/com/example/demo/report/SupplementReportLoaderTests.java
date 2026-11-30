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

        assertThat(repository.countReports()).isEqualTo(89);
        assertThat(repository.countTasks()).isEqualTo(174);
        assertThat(repository.findAuthors()).containsExactlyInAnyOrder("陳大明", "林小華", "張威廉", "黃雅婷", "李哲宇");
        try (var connection = database.getConnection();
                var rows = connection.createStatement().executeQuery(
                        "SELECT COUNT(*) FROM daily_reports WHERE project NOT LIKE '%（AI 模擬資料）'")) {
            rows.next();
            assertThat(rows.getInt(1)).isZero();
        }
    }

    @Test
    void theLegacyTestFixtureStillLoadsForTheTestsThatRelyOnIt() throws Exception {
        new SupplementReportLoader(repository, true, "/Data/legacy_supplement_fixture.json").run();

        assertThat(repository.countReports()).isEqualTo(20);
        assertThat(repository.findAuthors()).containsExactlyInAnyOrder("陳大明", "林小華", "張威廉", "黃雅婷", "李哲宇");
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
    void loadsTasksWithDefaultsForMissingFields() throws Exception {
        String json = """
                [{"report_id":"R1","date":"2026-11-20","author":"甲","role":"工程師","role_access":"DEVELOPER",
                  "project":"P","tasks":[{"task_name":"做某件事","progress_percent":40,"blocked":true,"blocker_note":"等人"},
                                          {"task_name":"另一件事"}]}]
                """;

        int imported = new SupplementReportLoader(repository, true)
                .load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

        assertThat(imported).isEqualTo(1);
        assertThat(repository.findTasksByReportId("R1")).extracting(StructuredTask::progressPercent)
                .containsExactly(40, 0);
        assertThat(repository.findTasksByReportId("R1").get(0).blocked()).isTrue();
        assertThat(repository.findTasksByReportId("R1").get(1).priority()).isEqualTo(TaskPriority.MEDIUM);
    }
}
