package com.example.demo.onboarding;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class OnboardingKnowledgeLoaderTests {

    private static List<Map<String, Object>> read(String resource) throws Exception {
        try (InputStream in = OnboardingKnowledgeLoaderTests.class.getResourceAsStream(resource)) {
            assertThat(in).as(resource).isNotNull();
            return new ObjectMapper().readValue(in, new TypeReference<>() {});
        }
    }

    @Test
    void bundledPolicyAndSopFilesAreValidAndHaveUniqueIds() throws Exception {
        List<Document> policies = OnboardingKnowledgeLoader.toDocuments(
                read(OnboardingKnowledgeLoader.POLICY_RESOURCE), "company_policy");
        List<Document> sops = OnboardingKnowledgeLoader.toDocuments(
                read(OnboardingKnowledgeLoader.SOP_RESOURCE), "onboarding_sop");

        assertThat(policies).isNotEmpty();
        assertThat(sops).isNotEmpty();
        List<Document> all = new java.util.ArrayList<>(policies);
        all.addAll(sops);
        assertThat(new HashSet<>(all.stream().map(Document::getId).toList())).hasSameSizeAs(all);
        assertThat(all).allSatisfy(document -> {
            assertThat(document.getMetadata().get("document_id").toString()).startsWith("DOC-");
            assertThat(document.getMetadata()).containsEntry("role_access", "PUBLIC");
            assertThat(document.getText()).contains("文件編號:", "標題:", "內容:");
        });
        assertThat(policies).allSatisfy(document ->
                assertThat(document.getMetadata()).containsEntry("source_type", "company_policy"));
        assertThat(sops).allSatisfy(document ->
                assertThat(document.getMetadata()).containsEntry("source_type", "onboarding_sop"));
    }

    @Test
    void dailyReportGuideIncludesAFictionalExampleAndTheCommand() throws Exception {
        Document guide = OnboardingKnowledgeLoader.toDocuments(
                        read(OnboardingKnowledgeLoader.SOP_RESOURCE), "onboarding_sop").stream()
                .filter(document -> "DOC-SOP-REPORT-001".equals(document.getMetadata().get("document_id")))
                .findFirst().orElseThrow();

        assertThat(guide.getText()).contains(
                "完成任務", "遇到的問題", "明日計畫", "虛構", "不是任何同仁的真實日報", "新增日報：");
    }

    @Test
    void sameDocumentIdAlwaysProducesTheSameUuid() throws Exception {
        List<Map<String, Object>> entries = read(OnboardingKnowledgeLoader.SOP_RESOURCE);
        assertThat(OnboardingKnowledgeLoader.toDocuments(entries, "onboarding_sop").get(0).getId())
                .isEqualTo(OnboardingKnowledgeLoader.toDocuments(entries, "onboarding_sop").get(0).getId());
    }

    @Test
    void rejectsEntriesMissingRequiredFields() {
        assertThatThrownBy(() -> OnboardingKnowledgeLoader.toDocuments(
                List.of(Map.of("document_id", "DOC-X", "title", "沒有內容")), "company_policy"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("document_id、title、content");
    }

    @Test
    void writesEveryDocumentToItsOwnCollectionWhenEnabled() throws Exception {
        VectorStore policy = mock(VectorStore.class);
        VectorStore sop = mock(VectorStore.class);
        int policyCount = read(OnboardingKnowledgeLoader.POLICY_RESOURCE).size();
        int sopCount = read(OnboardingKnowledgeLoader.SOP_RESOURCE).size();

        new OnboardingKnowledgeLoader(policy, sop, new ObjectMapper(), true).run();

        verify(policy, times(policyCount)).add(anyList());
        verify(sop, times(sopCount)).add(anyList());
    }

    @Test
    void doesNothingWhenIngestionIsDisabled() throws Exception {
        VectorStore policy = mock(VectorStore.class);
        VectorStore sop = mock(VectorStore.class);

        new OnboardingKnowledgeLoader(policy, sop, new ObjectMapper(), false).run();

        verifyNoInteractions(policy, sop);
    }

    @Test
    void continuesStartupWhenEmbeddingQuotaIsExceeded() {
        VectorStore policy = mock(VectorStore.class);
        VectorStore sop = mock(VectorStore.class);
        doThrow(HttpClientErrorException.create(
                        HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", HttpHeaders.EMPTY,
                        new byte[0], StandardCharsets.UTF_8))
                .when(policy).add(anyList());

        assertThatCode(() -> new OnboardingKnowledgeLoader(policy, sop, new ObjectMapper(), true).run())
                .doesNotThrowAnyException();
        verify(policy).add(anyList());
        verifyNoInteractions(sop);
    }
}
