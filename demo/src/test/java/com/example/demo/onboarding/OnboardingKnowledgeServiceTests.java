package com.example.demo.onboarding;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OnboardingKnowledgeServiceTests {

    private static Document doc(String id, String title, String text) {
        return new Document(id, text, Map.of("document_id", id, "title", title));
    }

    @Test
    void searchesBothCollectionsAndBuildsContextWithSources() {
        VectorStore policy = mock(VectorStore.class);
        VectorStore sop = mock(VectorStore.class);
        when(sop.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                doc("DOC-SOP-REPORT-001", "每日日報撰寫指南與公版範例", "日報包含三個部分")));
        when(policy.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(
                doc("DOC-POLICY-LEAVE-001", "請假與特休制度（範例）", "到職滿 6 個月可享 3 天特休")));
        OnboardingKnowledgeService service = new OnboardingKnowledgeService(policy, sop);

        OnboardingKnowledgeService.Retrieval retrieval = service.retrieve("日報怎麼寫？");

        assertThat(retrieval.isEmpty()).isFalse();
        assertThat(retrieval.contextText()).contains(
                "【新人導引 SOP】", "日報包含三個部分", "【公司政策】", "3 天特休",
                "每日日報撰寫指南與公版範例 (DOC-SOP-REPORT-001)");
        assertThat(retrieval.sources()).containsExactly(
                new OnboardingKnowledgeService.Source("新人導引 SOP", "每日日報撰寫指南與公版範例 (DOC-SOP-REPORT-001)"),
                new OnboardingKnowledgeService.Source("公司政策", "請假與特休制度（範例） (DOC-POLICY-LEAVE-001)"));
        ArgumentCaptor<SearchRequest> request = ArgumentCaptor.forClass(SearchRequest.class);
        verify(sop).similaritySearch(request.capture());
        assertThat(request.getValue().getQuery()).isEqualTo("日報怎麼寫？");
        assertThat(request.getValue().hasFilterExpression()).isFalse();
    }

    @Test
    void isEmptyWhenNothingMatchesOrStoresReturnNull() {
        VectorStore policy = mock(VectorStore.class);
        VectorStore sop = mock(VectorStore.class);
        when(sop.similaritySearch(any(SearchRequest.class))).thenReturn(null);
        when(policy.similaritySearch(any(SearchRequest.class))).thenReturn(List.of());

        OnboardingKnowledgeService.Retrieval retrieval =
                new OnboardingKnowledgeService(policy, sop).retrieve("某個沒有文件的問題");

        assertThat(retrieval.isEmpty()).isTrue();
        assertThat(retrieval.sources()).isEmpty();
    }
}
