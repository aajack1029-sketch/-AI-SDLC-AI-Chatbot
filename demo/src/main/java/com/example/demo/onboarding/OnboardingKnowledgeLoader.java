package com.example.demo.onboarding;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 啟動時把公司政策 (company_policy) 與新人導引 SOP (onboarding_sop) 寫入各自的 Qdrant collection。
 * 文件以 document_id 產生固定 UUID，重複啟動只會覆寫、不會產生重複資料。
 * 開關為 {@code app.onboarding.ingestion.enabled}（預設開啟），與日報匯入的 {@code app.ingestion.enabled}
 * 彼此獨立：這些文件只有幾份、重複寫入成本很低，不該因為關閉日報重新匯入而一併停用。
 */
@Slf4j
@Component
public class OnboardingKnowledgeLoader implements CommandLineRunner {

    static final String POLICY_RESOURCE = "/Data/company_policy.json";
    static final String SOP_RESOURCE = "/Data/onboarding_sop.json";

    private final VectorStore companyPolicyVectorStore;
    private final VectorStore onboardingSopVectorStore;
    private final ObjectMapper objectMapper;
    private final boolean ingestionEnabled;

    public OnboardingKnowledgeLoader(
            @Qualifier("companyPolicyVectorStore") VectorStore companyPolicyVectorStore,
            @Qualifier("onboardingSopVectorStore") VectorStore onboardingSopVectorStore,
            ObjectMapper objectMapper,
            @Value("${app.onboarding.ingestion.enabled:true}") boolean ingestionEnabled) {
        this.companyPolicyVectorStore = companyPolicyVectorStore;
        this.onboardingSopVectorStore = onboardingSopVectorStore;
        this.objectMapper = objectMapper;
        this.ingestionEnabled = ingestionEnabled;
    }

    @Override
    public void run(String... args) throws Exception {
        if (!ingestionEnabled) {
            log.info("啟動時資料匯入已停用，保留 Qdrant 中現有的公司政策與新人導引資料");
            return;
        }
        try {
            int policies = load(companyPolicyVectorStore, POLICY_RESOURCE, "company_policy");
            int sops = load(onboardingSopVectorStore, SOP_RESOURCE, "onboarding_sop");
            log.info("已寫入 {} 筆公司政策、{} 筆新人導引 SOP 至 Qdrant", policies, sops);
        } catch (HttpClientErrorException.TooManyRequests exception) {
            log.warn(
                    "Embedding quota reached while loading onboarding knowledge; remaining documents were skipped. "
                            + "The backend will continue, but policy/SOP semantic search may be incomplete.");
        }
    }

    private int load(VectorStore store, String resource, String sourceType) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("未找到必要的 " + resource);
            }
            List<Document> documents = toDocuments(
                    objectMapper.readValue(in, new TypeReference<List<Map<String, Object>>>() {}),
                    sourceType);
            for (Document document : documents) {
                store.add(List.of(document));
            }
            return documents.size();
        }
    }

    static List<Document> toDocuments(List<Map<String, Object>> entries, String sourceType) {
        return entries.stream().map(entry -> {
            String documentId = text(entry, "document_id");
            String title = text(entry, "title");
            String content = text(entry, "content");
            if (documentId.isBlank() || title.isBlank() || content.isBlank()) {
                throw new IllegalStateException(
                        sourceType + " 文件必須包含 document_id、title、content：" + entry.keySet());
            }
            Map<String, Object> metadata = new HashMap<>();
            metadata.put("document_id", documentId);
            metadata.put("title", title);
            metadata.put("category", text(entry, "category"));
            metadata.put("source_type", sourceType);
            metadata.put("role_access", "PUBLIC");
            String uuid = UUID.nameUUIDFromBytes(documentId.getBytes(StandardCharsets.UTF_8)).toString();
            return new Document(uuid,
                    "文件編號: %s\n標題: %s\n內容: %s".formatted(documentId, title, content),
                    metadata);
        }).toList();
    }

    private static String text(Map<String, Object> entry, String key) {
        Object value = entry.get(key);
        return value == null ? "" : value.toString().trim();
    }
}
