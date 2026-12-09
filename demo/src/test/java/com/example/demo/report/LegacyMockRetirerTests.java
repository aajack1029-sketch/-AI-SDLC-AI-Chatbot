package com.example.demo.report;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class LegacyMockRetirerTests {

    private EmbeddedDatabase database;
    private DailyReportSqlRepository repository;
    private VectorStore vectorStore;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new DailyReportSqlRepository(database);
        vectorStore = mock(VectorStore.class);
        save("REP-SIM-20261101-01");
        save("REP-SIM-20261102-02");
        save("REP-MOCK-MANAGER-20261102-01");
        save("REP-20260914-01");
        save("REP-SC-20261103-01");
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private void save(String id) {
        repository.save(new StructuredReport(id, LocalDate.parse("2026-11-02"), "甲", "工程師", "P", "DEVELOPER",
                List.of(new StructuredTask("做某件事", 10, TaskPriority.MEDIUM, false, null))));
    }

    @Test
    void removesOnlyTheLegacySupplementAndTheFictionalManagerReport() {
        int removed = new LegacyMockRetirer(repository, vectorStore, true).retire();

        assertThat(removed).isGreaterThanOrEqualTo(4);
        assertThat(repository.countReports()).isEqualTo(1);
        assertThat(repository.findTasksByReportId("REP-SIM-20261101-01")).isEmpty();
        assertThat(repository.findTasksByReportId("REP-MOCK-MANAGER-20261102-01")).isEmpty();
        assertThat(repository.findTasksByReportId("REP-20260914-01")).isEmpty();
        assertThat(repository.findTasksByReportId("REP-SC-20261103-01")).hasSize(1);
        verify(vectorStore).delete(org.mockito.ArgumentMatchers.<List<String>>argThat(ids ->
                ids.contains(java.util.UUID.nameUUIDFromBytes(
                        "REP-20260914-01".getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString())));
        verify(vectorStore).delete(any(org.springframework.ai.vectorstore.filter.Filter.Expression.class));
    }

    @Test
    void runningTwiceIsHarmless() {
        LegacyMockRetirer retirer = new LegacyMockRetirer(repository, vectorStore, true);

        retirer.retire();

        assertThat(retirer.retire()).isZero();
        assertThat(repository.countReports()).isEqualTo(1);
    }

    @Test
    void aVectorStoreFailureStopsStartupToAvoidLeavingStaleSearchResults() {
        doThrow(new IllegalStateException("qdrant down")).when(vectorStore)
                .delete(org.mockito.ArgumentMatchers.<List<String>>any());

        assertThatThrownBy(() -> new LegacyMockRetirer(repository, vectorStore, true).retire())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Qdrant");
        assertThat(repository.countReports()).isEqualTo(1);
    }

    @Test
    void canBeSwitchedOff() {
        int removed = new LegacyMockRetirer(repository, vectorStore, false).retire();

        assertThat(removed).isZero();
        assertThat(repository.countReports()).isEqualTo(5);
        verify(vectorStore, never()).delete(any(org.springframework.ai.vectorstore.filter.Filter.Expression.class));
    }
}
