package com.example.demo.report;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.web.client.HttpClientErrorException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HandoverTaskVectorIndexerTests {

    private EmbeddedDatabase database;
    private DailyReportSqlRepository repository;
    private VectorStore vectorStore;
    private HandoverTaskVectorIndexer indexer;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new DailyReportSqlRepository(database);
        vectorStore = mock(VectorStore.class);
        indexer = new HandoverTaskVectorIndexer(repository, vectorStore);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void indexesOnlySanitizedTaskFields() {
        LocalDate today = LocalDate.now();
        repository.save(new StructuredReport("REP-SAFE", today, "陳大明", null, "project-a", "DEVELOPER",
                List.of(
                        new StructuredTask("修正登入流程", 60, TaskPriority.HIGH, true, "等待驗證"),
                        new StructuredTask("病假私人原因", 0, TaskPriority.LOW, false, null))));

        indexer.indexReport("REP-SAFE");

        verify(vectorStore).add(org.mockito.ArgumentMatchers.argThat(documents -> {
            Document document = documents.get(0);
            return document.getText().contains("project_id: project-a")
                    && document.getText().contains("task_name: 修正登入流程")
                    && document.getText().contains("blocker: 等待驗證")
                    && !document.getText().contains("病假私人原因")
                    && !document.getText().contains("tomorrow_plan")
                    && document.getMetadata().keySet()
                            .containsAll(List.of("report_id", "author", "role_access", "project", "date",
                                    "report_epoch_day"));
        }));
    }

    @Test
    void startupContinuesWhenEmbeddingQuotaIsExceeded() {
        LocalDate today = LocalDate.now();
        repository.save(new StructuredReport("REP-1", today, "陳大明", null, "project-a", "DEVELOPER",
                List.of(new StructuredTask("修正登入流程", 60, TaskPriority.HIGH, false, null))));
        repository.save(new StructuredReport("REP-2", today, "陳大明", null, "project-a", "DEVELOPER",
                List.of(new StructuredTask("更新報表", 40, TaskPriority.MEDIUM, false, null))));

        doNothing().doThrow(HttpClientErrorException.create(
                        HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", HttpHeaders.EMPTY,
                        new byte[0], StandardCharsets.UTF_8))
                .when(vectorStore).add(any());

        assertThatCode(() -> indexer.run()).doesNotThrowAnyException();
        verify(vectorStore, times(2)).add(any());
    }

    @Test
    void startupSkipsReportsThatAreAlreadyIndexed() {
        LocalDate today = LocalDate.now();
        repository.save(new StructuredReport("REP-OLD", today, "陳大明", null, "project-a", "DEVELOPER",
                List.of(new StructuredTask("修正登入流程", 60, TaskPriority.HIGH, false, null))));
        repository.save(new StructuredReport("REP-NEW", today, "陳大明", null, "project-a", "DEVELOPER",
                List.of(new StructuredTask("更新報表", 40, TaskPriority.MEDIUM, false, null))));
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                new Document("existing", "projection", Map.of("report_id", "REP-OLD"))));

        indexer.run();

        org.mockito.ArgumentCaptor<List<Document>> added = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(vectorStore, times(1)).add(added.capture());
        assertThat(added.getValue()).hasSize(1);
        assertThat(added.getValue().get(0).getMetadata()).containsEntry("report_id", "REP-NEW");
    }

    @Test
    void startupIndexesEverythingWhenTheExistingCheckFails() {
        LocalDate today = LocalDate.now();
        repository.save(new StructuredReport("REP-1", today, "陳大明", null, "project-a", "DEVELOPER",
                List.of(new StructuredTask("修正登入流程", 60, TaskPriority.HIGH, false, null))));
        when(vectorStore.similaritySearch(any(SearchRequest.class)))
                .thenThrow(new IllegalStateException("qdrant down"));

        assertThatCode(() -> indexer.run()).doesNotThrowAnyException();
        verify(vectorStore, times(1)).add(any());
    }

    @Test
    void filtersSanitizedQdrantSearchByAuthorProjectAndDelegationDates() {
        LocalDate today = LocalDate.now();
        Document result = new Document("vector-id", "safe projection", Map.of(
                "report_id", "REP-SAFE",
                "author", "陳大明",
                "project", "PRJ-01",
                "report_epoch_day", today.toEpochDay()));
        Document unauthorizedProject = new Document("unauthorized-vector-id", "must be filtered", Map.of(
                "report_id", "REP-SECRET",
                "author", "陳大明",
                "project", "PRJ-02",
                "report_epoch_day", today.toEpochDay()));
        when(vectorStore.similaritySearch(any(SearchRequest.class)))
                .thenReturn(List.of(result, unauthorizedProject));

        List<String> reportIds = indexer.findRelevantReportIds("登入工作", "陳大明",
                List.of(new HandoverDelegationRepository.DelegationScope(
                        "PRJ-01", today.minusDays(2), today)),
                today.minusDays(1), today);

        assertThat(reportIds).containsExactly("REP-SAFE");
        org.mockito.ArgumentCaptor<SearchRequest> request =
                org.mockito.ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(request.capture());
        assertThat(request.getValue().getFilterExpression().toString())
                .contains("author", "陳大明", "project", "PRJ-01", "report_epoch_day")
                .doesNotContain("PRJ-02");
    }
}
