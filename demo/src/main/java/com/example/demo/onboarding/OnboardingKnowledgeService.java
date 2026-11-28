package com.example.demo.onboarding;

import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** 從公司政策與新人導引 SOP 兩個 collection 檢索與新人問題相關的文件。 */
@Service
public class OnboardingKnowledgeService {

    public static final String POLICY_LABEL = "公司政策";
    public static final String SOP_LABEL = "新人導引 SOP";

    private final VectorStore companyPolicyVectorStore;
    private final VectorStore onboardingSopVectorStore;

    public OnboardingKnowledgeService(
            @Qualifier("companyPolicyVectorStore") VectorStore companyPolicyVectorStore,
            @Qualifier("onboardingSopVectorStore") VectorStore onboardingSopVectorStore) {
        this.companyPolicyVectorStore = companyPolicyVectorStore;
        this.onboardingSopVectorStore = onboardingSopVectorStore;
    }

    public record Source(String label, String reference) {}

    public record Retrieval(String contextText, List<Source> sources) {
        public boolean isEmpty() {
            return contextText == null || contextText.isBlank();
        }
    }

    public Retrieval retrieve(String userQuery) {
        SearchRequest request = SearchRequest.builder()
                .query(userQuery)
                .topK(3)
                .similarityThreshold(0.2)
                .build();
        StringBuilder context = new StringBuilder();
        List<Source> sources = new ArrayList<>();
        append(context, sources, SOP_LABEL, onboardingSopVectorStore.similaritySearch(request));
        append(context, sources, POLICY_LABEL, companyPolicyVectorStore.similaritySearch(request));
        return new Retrieval(context.toString(), List.copyOf(sources));
    }

    private static void append(
            StringBuilder context, List<Source> sources, String label, List<Document> documents) {
        if (documents == null) {
            return;
        }
        List<Document> usable = documents.stream()
                .filter(Objects::nonNull)
                .filter(document -> StringUtils.hasText(document.getText()))
                .toList();
        if (usable.isEmpty()) {
            return;
        }
        if (!context.isEmpty()) {
            context.append("\n---\n");
        }
        context.append("【").append(label).append("】\n").append(usable.stream()
                .map(document -> "【來源：" + reference(document) + "】\n" + document.getText())
                .collect(Collectors.joining("\n---\n")));
        usable.forEach(document -> sources.add(new Source(label, reference(document))));
    }

    private static String reference(Document document) {
        Object title = document.getMetadata().get("title");
        Object id = document.getMetadata().get("document_id");
        boolean hasTitle = title != null && StringUtils.hasText(title.toString());
        boolean hasId = id != null && StringUtils.hasText(id.toString());
        if (hasTitle && hasId) {
            return title + " (" + id + ")";
        }
        return hasTitle ? title.toString() : hasId ? id.toString() : "檢索文件";
    }
}
