package com.example.demo;

import com.example.demo.dto.ExtractedDailyReport;
import com.example.demo.dto.RoleAccess;
import com.example.demo.report.ReportTaskRecorder;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class VectorIngestionServiceTests {

    @Test
    void knowledgeDocumentsWithoutRoleAccessAreManagerOnly() {
        assertThat(VectorIngestionService.resolveKnowledgeRoleAccess("DOC-1", null)).isEqualTo("MANAGER");
        assertThat(VectorIngestionService.resolveKnowledgeRoleAccess("DOC-1", " ")).isEqualTo("MANAGER");
        assertThat(VectorIngestionService.resolveKnowledgeRoleAccess("DOC-1", " developer ")).isEqualTo("DEVELOPER");
        assertThat(VectorIngestionService.resolveKnowledgeRoleAccess("DOC-1", "PUBLIC")).isEqualTo("PUBLIC");
    }

    @Test
    void invalidKnowledgeRoleAccessStopsIngestionInsteadOfBeingIgnored() {
        assertThatThrownBy(() -> VectorIngestionService.resolveKnowledgeRoleAccess("DOC-1", "EVERYONE"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DOC-1");
    }

    @Test
    void everyBundledKnowledgeDocumentDeclaresAValidRoleAccess() throws Exception {
        try (java.io.InputStream in = getClass().getResourceAsStream("/Data/knowledge_docs.json")) {
            java.util.List<java.util.Map<String, Object>> documents = new ObjectMapper().readValue(
                    in, new com.fasterxml.jackson.core.type.TypeReference<>() {});
            assertThat(documents).isNotEmpty();
            for (java.util.Map<String, Object> document : documents) {
                assertThat(document.get("role_access"))
                        .as("role_access of %s", document.get("document_id"))
                        .isIn("PUBLIC", "DEVELOPER", "MANAGER");
            }
        }
    }

    @Test
    void skipsIngestionWhenDisabled() {
        VectorStore knowledgeDocsVectorStore = mock(VectorStore.class);
        VectorStore dailyReportsVectorStore = mock(VectorStore.class);
        VectorIngestionService service =
                new VectorIngestionService(
                        knowledgeDocsVectorStore,
                        dailyReportsVectorStore,
                        new ObjectMapper(),
                        chatClientBuilder(),
                        false,
                        0);

        assertThatCode(() -> service.run()).doesNotThrowAnyException();
        verifyNoInteractions(knowledgeDocsVectorStore, dailyReportsVectorStore);
    }

    @Test
    void continuesStartupWhenEmbeddingQuotaIsExceeded() {
        VectorStore knowledgeDocsVectorStore = mock(VectorStore.class);
        VectorStore dailyReportsVectorStore = mock(VectorStore.class);
        doThrow(org.springframework.web.client.HttpClientErrorException.create(
                        HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", HttpHeaders.EMPTY,
                        new byte[0], StandardCharsets.UTF_8))
                .when(knowledgeDocsVectorStore).add(any());
        VectorIngestionService service = new VectorIngestionService(
                knowledgeDocsVectorStore,
                dailyReportsVectorStore,
                new ObjectMapper(),
                chatClientBuilder(),
                true,
                0);

        assertThatCode(() -> service.run()).doesNotThrowAnyException();
        verify(knowledgeDocsVectorStore).add(any());
        verifyNoInteractions(dailyReportsVectorStore);
    }

    @Test
    void writesReportAccessLabelIntoDailyReportMetadata() throws Exception {
        VectorStore knowledgeDocsVectorStore = mock(VectorStore.class);
        VectorStore dailyReportsVectorStore = mock(VectorStore.class);
        VectorIngestionService service = new VectorIngestionService(
                knowledgeDocsVectorStore,
                dailyReportsVectorStore,
                new ObjectMapper(),
                chatClientBuilder(),
                true,
                1);

        service.run();

        verify(dailyReportsVectorStore).add(argThat(documents ->
                documents.size() == 1
                        && "DEVELOPER".equals(documents.get(0).getMetadata().get("role_access"))
                        && "PRJ-INFRA-OPS".equals(documents.get(0).getMetadata().get("project_id"))
                        && "X8dZEok5sFYJpXPNJhuBG31Vw2y2"
                                .equals(documents.get(0).getMetadata().get("author_uid"))));
    }

    @Test
    void indexesTheSameStructuredReportIdentityProjectAndProgressForSemanticSearch() throws Exception {
        VectorStore knowledgeDocsVectorStore = mock(VectorStore.class);
        VectorStore dailyReportsVectorStore = mock(VectorStore.class);
        VectorIngestionService service = new VectorIngestionService(
                knowledgeDocsVectorStore,
                dailyReportsVectorStore,
                new ObjectMapper(),
                chatClientBuilder(),
                true,
                0);
        service.setPacingMillis(0, 0);

        service.run();

        // 日報分小批寫入，所以把每一批收集起來再合併檢查
        org.mockito.ArgumentCaptor<List<Document>> added =
                org.mockito.ArgumentCaptor.forClass(List.class);
        verify(dailyReportsVectorStore, atLeastOnce()).add(added.capture());
        List<Document> allAdded = added.getAllValues().stream().flatMap(List::stream).toList();
        assertThat(allAdded).hasSize(162);
        Document dailyReport = allAdded.stream()
                .filter(document -> "REP-SC-20261209-07"
                        .equals(document.getMetadata().get("report_id")))
                .findFirst().orElseThrow();
        assertThat(dailyReport.getMetadata())
                .containsEntry("author", "林小華")
                .containsEntry("author_uid", "h03g93AUWXMhp3BALOVHn8mct5n1")
                .containsEntry("project", "PRJ-SEC-AUDIT")
                .containsEntry("project_id", "PRJ-SEC-AUDIT")
                .containsEntry("date", "2026-12-09")
                .containsEntry("role_access", "DEVELOPER");
        assertThat(dailyReport.getText()).contains("等待外部安全審查回覆", "25%", "卡關");
    }

    @Test
    void enforcesAuthenticatedRoleWhenWritingAnExtractedReport() {
        VectorStore knowledgeDocsVectorStore = mock(VectorStore.class);
        VectorStore dailyReportsVectorStore = mock(VectorStore.class);
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        ExtractedDailyReport extracted = new ExtractedDailyReport(
                "REP-20261120-01",
                "林小華",
                LocalDate.of(2026, 11, 20),
                RoleAccess.MANAGER,
                "192.168.1.208",
                "完成金流模組測試");
        when(chatClient.prompt()
                        .system(anyString())
                        .user(anyString())
                        .call()
                        .entity(ExtractedDailyReport.class))
                .thenReturn(extracted);
        VectorIngestionService service = new VectorIngestionService(
                knowledgeDocsVectorStore,
                dailyReportsVectorStore,
                new ObjectMapper().findAndRegisterModules(),
                chatClientBuilder(chatClient),
                false,
                0);

        ExtractedDailyReport result =
                service.ingestRawReport("我是林小華，金流測試完成", RoleAccess.DEVELOPER);

        assertThat(result.roleAccess()).isEqualTo(RoleAccess.DEVELOPER);
        assertThat(result.ipAddress()).isEqualTo("192.168.1.208");
        verify(dailyReportsVectorStore).add(argThat(documents ->
                documents.size() == 1
                        && "DEVELOPER".equals(
                                documents.get(0).getMetadata().get("role_access"))
                        && "192.168.1.208".equals(
                                documents.get(0).getMetadata().get("ip_address"))));
        verifyNoInteractions(knowledgeDocsVectorStore);
    }

    private VectorIngestionService serviceWithExtractedReport(ReportTaskRecorder recorder) {
        return serviceWithExtractedReport(recorder, mock(VectorStore.class));
    }

    private VectorIngestionService serviceWithExtractedReport(ReportTaskRecorder recorder, VectorStore reports) {
        return serviceWithExtractedReport(recorder, reports, null);
    }

    private VectorIngestionService serviceWithExtractedReport(
            ReportTaskRecorder recorder, VectorStore reports, String project) {
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(chatClient.prompt()
                        .system(anyString())
                        .user(anyString())
                        .call()
                        .entity(ExtractedDailyReport.class))
                .thenReturn(new ExtractedDailyReport(
                        "REP-20261120-01",
                        "林小華",
                        LocalDate.of(2026, 11, 20),
                        RoleAccess.MANAGER,
                        "192.168.1.208",
                        "完成金流模組測試",
                        project));
        VectorIngestionService service = new VectorIngestionService(
                mock(VectorStore.class),
                reports,
                new ObjectMapper().findAndRegisterModules(),
                chatClientBuilder(chatClient),
                false,
                0);
        service.setTaskRecorder(recorder);
        return service;
    }

    @Test
    void persistsTheExtractedProjectForDelegationScopeChecks() {
        ReportTaskRecorder recorder = mock(ReportTaskRecorder.class);
        VectorStore reports = mock(VectorStore.class);
        VectorIngestionService service = serviceWithExtractedReport(recorder, reports, "project-a");

        ExtractedDailyReport result =
                service.ingestRawReport("我是林小華，金流測試完成", RoleAccess.DEVELOPER);

        assertThat(result.project()).isEqualTo("project-a");
        verify(recorder).record(anyString(), eq(LocalDate.of(2026, 11, 20)),
                eq("林小華"), eq("DEVELOPER"), eq("project-a"), eq("我是林小華，金流測試完成"));
        verify(reports).add(org.mockito.ArgumentMatchers.argThat(documents ->
                "project-a".equals(documents.get(0).getMetadata().get("project"))));
    }

    @Test
    void persistsTheAuthenticatedUidInVectorMetadataAndSqlRecorderInput() {
        ReportTaskRecorder recorder = mock(ReportTaskRecorder.class);
        VectorStore reports = mock(VectorStore.class);
        VectorIngestionService service = serviceWithExtractedReport(recorder, reports, "project-a");

        service.ingestRawReport(
                "我是林小華，金流測試完成", RoleAccess.DEVELOPER, "林小華", "firebase-dev-1");

        verify(recorder).recordAuthenticated(anyString(), eq(LocalDate.of(2026, 11, 20)),
                eq("林小華"), eq("DEVELOPER"), eq("project-a"),
                eq("我是林小華，金流測試完成"), eq("firebase-dev-1"));
        verify(reports).add(org.mockito.ArgumentMatchers.argThat(documents ->
                "firebase-dev-1".equals(documents.get(0).getMetadata().get("author_uid"))));
    }

    @Test
    void recordsTasksIntoSqlWithTheAuthenticatedRole() {
        ReportTaskRecorder recorder = mock(ReportTaskRecorder.class);
        VectorIngestionService service = serviceWithExtractedReport(recorder);

        service.ingestRawReport("我是林小華，金流測試完成", RoleAccess.DEVELOPER);

        verify(recorder).record(
                startsWith("REP-20261120-"),
                eq(LocalDate.of(2026, 11, 20)),
                eq("林小華"),
                eq("DEVELOPER"),
                eq("我是林小華，金流測試完成"));
    }

    @Test
    void retriesOnceAndKeepsTheReportWhenTheSecondSqlAttemptWorks() {
        ReportTaskRecorder recorder = mock(ReportTaskRecorder.class);
        when(recorder.record(anyString(), any(LocalDate.class), anyString(), anyString(), anyString()))
                .thenThrow(new IllegalStateException("gemini down"))
                .thenReturn(1);
        VectorIngestionService service = serviceWithExtractedReport(recorder);

        ExtractedDailyReport result =
                service.ingestRawReport("我是林小華，金流測試完成", RoleAccess.DEVELOPER);

        assertThat(result.reportId()).startsWith("REP-20261120-");
        verify(recorder, times(2)).record(anyString(), any(LocalDate.class), anyString(), anyString(), anyString());
    }

    @Test
    void rollsTheVectorDocumentBackWhenSqlRecordingKeepsFailing() {
        ReportTaskRecorder recorder = mock(ReportTaskRecorder.class);
        doThrow(new IllegalStateException("db down"))
                .when(recorder).record(anyString(), any(LocalDate.class), anyString(), anyString(), anyString());
        VectorStore reports = mock(VectorStore.class);
        VectorIngestionService service = serviceWithExtractedReport(recorder, reports);

        assertThatThrownBy(() -> service.ingestRawReport("我是林小華，金流測試完成", RoleAccess.DEVELOPER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("已復原");

        org.mockito.ArgumentCaptor<List<Document>> added = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(reports).add(added.capture());
        String documentId = added.getValue().get(0).getId();
        verify(reports).delete(List.of(documentId));
    }

    @Test
    void neverTrustsAReportIdReadFromTheText() {
        VectorStore reports = mock(VectorStore.class);
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(chatClient.prompt().system(anyString()).user(anyString()).call()
                        .entity(ExtractedDailyReport.class))
                .thenReturn(new ExtractedDailyReport(
                        "REP-20261006-01", "林小華", LocalDate.of(2026, 11, 20),
                        RoleAccess.DEVELOPER, "NONE", "完成測試"));
        VectorIngestionService service = new VectorIngestionService(
                mock(VectorStore.class), reports, new ObjectMapper().findAndRegisterModules(),
                chatClientBuilder(chatClient), false, 0);

        ExtractedDailyReport result = service.ingestRawReport("日報編號 REP-20261006-01 ...", RoleAccess.DEVELOPER, "林小華");

        assertThat(result.reportId()).isNotEqualTo("REP-20261006-01").startsWith("REP-20261120-");
    }

    @Test
    void authenticatedAuthorOverridesTheAuthorReadFromTheText() {
        VectorStore dailyReportsVectorStore = mock(VectorStore.class);
        ChatClient chatClient = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(chatClient.prompt().system(anyString()).user(anyString()).call()
                        .entity(ExtractedDailyReport.class))
                .thenReturn(new ExtractedDailyReport(
                        null, "陳大明", LocalDate.of(2026, 11, 20), RoleAccess.DEVELOPER, "NONE", "完成測試"));
        VectorIngestionService service = new VectorIngestionService(
                mock(VectorStore.class), dailyReportsVectorStore, new ObjectMapper().findAndRegisterModules(),
                chatClientBuilder(chatClient), false, 0);

        ExtractedDailyReport result =
                service.ingestRawReport("我是陳大明，完成測試", RoleAccess.DEVELOPER, "林小華");

        assertThat(result.author()).isEqualTo("林小華");
        verify(dailyReportsVectorStore).add(argThat(documents ->
                "林小華".equals(documents.get(0).getMetadata().get("author"))));
    }

    private static org.springframework.web.client.HttpClientErrorException tooManyRequests() {
        return org.springframework.web.client.HttpClientErrorException.create(
                HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", HttpHeaders.EMPTY,
                new byte[0], StandardCharsets.UTF_8);
    }

    @Test
    void writesSimulatedReportsInSmallBatchesAndRetriesWhenRateLimited() {
        VectorStore reports = mock(VectorStore.class);
        doThrow(tooManyRequests()).doNothing().when(reports).add(any());
        VectorIngestionService service = new VectorIngestionService(
                mock(VectorStore.class), reports, new ObjectMapper().findAndRegisterModules(),
                chatClientBuilder(), true, 0);
        service.setPacingMillis(0, 0);

        assertThatCode(() -> service.run()).doesNotThrowAnyException();

        // 162 筆、每批 10 筆 = 17 批；第一批被限流重試一次，所以共 18 次呼叫
        verify(reports, times(18)).add(argThat(documents -> documents.size() <= 10));
    }

    @Test
    void givesUpAfterRepeatedRateLimitsWithoutFailingStartup() {
        VectorStore reports = mock(VectorStore.class);
        doThrow(tooManyRequests()).when(reports).add(any());
        VectorIngestionService service = new VectorIngestionService(
                mock(VectorStore.class), reports, new ObjectMapper().findAndRegisterModules(),
                chatClientBuilder(), true, 0);
        service.setPacingMillis(0, 0);

        assertThatCode(() -> service.run()).doesNotThrowAnyException();

        verify(reports, times(6)).add(any());
    }

    private static ChatClient.Builder chatClientBuilder() {
        return chatClientBuilder(mock(ChatClient.class));
    }

    private static ChatClient.Builder chatClientBuilder(ChatClient chatClient) {
        ChatClient.Builder builder = mock(ChatClient.Builder.class, RETURNS_SELF);
        when(builder.build()).thenReturn(chatClient);
        return builder;
    }
}
