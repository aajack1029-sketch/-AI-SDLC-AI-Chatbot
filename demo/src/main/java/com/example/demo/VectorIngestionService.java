package com.example.demo;

import com.example.demo.dto.ExtractedDailyReport;
import com.example.demo.dto.RoleAccess;
import com.example.demo.report.ReportTaskRecorder;
import com.example.demo.report.SimulatedCompanyReportDataset;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;

import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
public class VectorIngestionService implements CommandLineRunner {

    private final VectorStore knowledgeDocsVectorStore;
    private final VectorStore dailyReportsVectorStore;
    private final ObjectMapper objectMapper;
    private final ChatClient chatClient;
    private final boolean ingestionEnabled;
    private final int ingestionLimit;
    private ReportTaskRecorder taskRecorder;

    /** Gemini 免費額度約每分鐘 100 次 Embedding：日報分小批寫入，每批之間停一下，被限流時等待後重試。 */
    private static final int EMBEDDING_BATCH_SIZE = 10;
    private static final int MAX_ATTEMPTS_PER_BATCH = 6;
    private long retryWaitMillis = 20_000;
    private long batchPauseMillis = 6_000;

    public VectorIngestionService(
            @Qualifier("knowledgeDocsVectorStore") VectorStore knowledgeDocsVectorStore,
            @Qualifier("dailyReportsVectorStore") VectorStore dailyReportsVectorStore,
            ObjectMapper objectMapper,
            ChatClient.Builder chatClientBuilder,
            @Value("${app.ingestion.enabled:true}") boolean ingestionEnabled,
            @Value("${app.ingestion.limit:0}") int ingestionLimit) {
        this.knowledgeDocsVectorStore = knowledgeDocsVectorStore;
        this.dailyReportsVectorStore = dailyReportsVectorStore;
        this.objectMapper = objectMapper;
        this.chatClient = chatClientBuilder.build();
        this.ingestionEnabled = ingestionEnabled;
        this.ingestionLimit = ingestionLimit;
    }

    /** 測試用：把等待時間縮短 (正式環境使用預設值)。 */
    void setPacingMillis(long retryWaitMillis, long batchPauseMillis) {
        this.retryWaitMillis = retryWaitMillis;
        this.batchPauseMillis = batchPauseMillis;
    }

    /** 選擇性注入：有的話，新增日報時會同步把任務寫入 SQL。 */
    @Autowired(required = false)
    public void setTaskRecorder(ReportTaskRecorder taskRecorder) {
        this.taskRecorder = taskRecorder;
    }

    public ExtractedDailyReport ingestRawReport(String rawText, RoleAccess authenticatedRole) {
        return ingestRawReport(rawText, authenticatedRole, null);
    }

    /**
     * @param authenticatedAuthor 由登入帳號對應出的作者姓名；有值時覆蓋 Gemini 從文字讀出的作者，
     *                            避免用 A 的帳號輸入「我是 B…」而記在 B 名下。
     */
    public ExtractedDailyReport ingestRawReport(
            String rawText, RoleAccess authenticatedRole, String authenticatedAuthor) {
        return ingestRawReport(rawText, authenticatedRole, authenticatedAuthor, null);
    }

    public ExtractedDailyReport ingestRawReport(
            String rawText, RoleAccess authenticatedRole, String authenticatedAuthor, String authenticatedUid) {
        if (!StringUtils.hasText(rawText)) {
            throw new IllegalArgumentException("rawText must not be blank");
        }
        if (authenticatedRole == null) {
            throw new AccessDeniedException("An authenticated DEVELOPER or MANAGER role is required.");
        }

        LocalDate today = LocalDate.now();
        String extractInstructions = PromptLibrary.load("report-extraction").formatted(today.format(DateTimeFormatter.ISO_LOCAL_DATE));

        ExtractedDailyReport extracted = chatClient.prompt()
                .system(extractInstructions)
                .user(rawText)
                .call()
                .entity(ExtractedDailyReport.class);
        if (extracted == null) {
            throw new IllegalStateException("Gemini returned no structured daily report");
        }

        RoleAccess effectiveRole = authenticatedRole;
        // 日報編號一律由伺服器產生，不採用使用者文字或 LLM 讀出的編號，避免冒用或覆蓋既有日報 (Step 5g)
        String reportId = "REP-" + extracted.date().format(DateTimeFormatter.BASIC_ISO_DATE)
                        + "-" + UUID.randomUUID().toString().toUpperCase(Locale.ROOT);
        ExtractedDailyReport finalReport = new ExtractedDailyReport(
                reportId,
                StringUtils.hasText(authenticatedAuthor) ? authenticatedAuthor : extracted.author(),
                extracted.date(),
                effectiveRole,
                extracted.ipAddress(),
                extracted.summary(),
                extracted.project());

        Map<String, Object> metadata = new HashMap<>(Map.of(
                "report_id", finalReport.reportId(),
                "author", finalReport.author(),
                "date", finalReport.date().format(DateTimeFormatter.ISO_LOCAL_DATE),
                "role_access", effectiveRole.name(),
                "ip_address", finalReport.ipAddress()));
        if (finalReport.project() != null) {
            metadata.put("project", finalReport.project());
        }
        if (StringUtils.hasText(authenticatedUid)) {
            metadata.put("author_uid", authenticatedUid.trim());
        }
        String searchableContent = """
                日報編號: %s
                日期: %s
                撰寫人: %s
                專案: %s
                關聯 IP: %s
                工作摘要: %s
                """.formatted(
                finalReport.reportId(),
                finalReport.date().format(DateTimeFormatter.ISO_LOCAL_DATE),
                finalReport.author(),
                finalReport.project() == null ? "" : finalReport.project(),
                finalReport.ipAddress(),
                finalReport.summary());
        String documentId = UUID.randomUUID().toString();
        dailyReportsVectorStore.add(List.of(new Document(documentId, searchableContent, metadata)));
        try {
            recordTasks(finalReport, rawText, authenticatedUid);
        } catch (RuntimeException failure) {
            rollbackVectorDocument(documentId, finalReport.reportId());
            throw new IllegalStateException("日報任務寫入失敗，已復原，請稍後重新送出。", failure);
        }
        return finalReport;
    }

    /**
     * 把日報任務寫入 SQL；失敗時重試一次，仍失敗就丟出例外 (呼叫端會復原向量庫，避免兩邊資料不一致)。
     */
    private void recordTasks(ExtractedDailyReport report, String rawText, String authorUid) {
        if (taskRecorder == null) {
            return;
        }
        RuntimeException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                if (StringUtils.hasText(authorUid)) {
                    if (report.project() == null) {
                        taskRecorder.recordAuthenticated(report.reportId(), report.date(), report.author(),
                                report.roleAccess().name(), null, rawText, authorUid.trim());
                    } else {
                        taskRecorder.recordAuthenticated(report.reportId(), report.date(), report.author(),
                                report.roleAccess().name(), report.project(), rawText, authorUid.trim());
                    }
                } else if (report.project() == null) {
                    taskRecorder.record(report.reportId(), report.date(), report.author(),
                            report.roleAccess().name(), rawText);
                } else {
                    taskRecorder.record(report.reportId(), report.date(), report.author(),
                            report.roleAccess().name(), report.project(), rawText);
                }
                return;
            } catch (RuntimeException exception) {
                last = exception;
                log.warn("日報 {} 任務寫入 SQL 失敗 (第 {} 次)：{}",
                        report.reportId(), attempt, exception.getMessage());
            }
        }
        throw last;
    }

    /** 補償：SQL 寫入失敗時，把剛寫入向量庫的日報刪掉；刪除也失敗就留下明確的錯誤紀錄供人工處理。 */
    private void rollbackVectorDocument(String documentId, String reportId) {
        try {
            dailyReportsVectorStore.delete(List.of(documentId));
            log.warn("日報 {} 已從向量庫復原 (document {})", reportId, documentId);
        } catch (RuntimeException exception) {
            log.error("日報 {} 任務寫入失敗，且無法從向量庫復原 (document {})，需要人工清除：{}",
                    reportId, documentId, exception.getMessage());
        }
    }

    @Override
    public void run(String... args) throws Exception {
        if (ingestionLimit < 0) {
            throw new IllegalStateException("app.ingestion.limit must be zero or greater");
        }

        if (!ingestionEnabled) {
            log.info("啟動時資料匯入已停用，保留 Qdrant 中現有資料");
            return;
        }

        log.info("開始匯入權威知識文件與模擬公司日報至不同 Qdrant collections...");

        List<Document> knowledgeDocuments = loadKnowledgeDocuments();
        try {
            for (Document document : knowledgeDocuments) {
                knowledgeDocsVectorStore.add(List.of(document));
            }
            log.info("成功寫入 {} 筆權威知識文件至 Qdrant", knowledgeDocuments.size());

            List<SimulatedCompanyReportDataset.Entry> reports;
            try (InputStream inputStream = getClass().getResourceAsStream("/Data/simulated_company_reports.json")) {
                if (inputStream == null) {
                    throw new IllegalStateException("未找到必要的 /Data/simulated_company_reports.json 日報資料");
                }
                reports = SimulatedCompanyReportDataset.read(inputStream, objectMapper);
            }
            if (ingestionLimit > 0 && reports.size() > ingestionLimit) {
                reports = reports.subList(0, ingestionLimit);
                log.info("本次匯入限制為 {} 筆日報", ingestionLimit);
            }

            List<Document> documents = reports.stream().map(report -> {
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("report_id", report.reportId());
                metadata.put("date", report.date().format(DateTimeFormatter.ISO_LOCAL_DATE));
                metadata.put("author", report.author());
                metadata.put("author_uid", report.authorUid());
                metadata.put("role", report.role());
                metadata.put("project", report.projectId());
                metadata.put("project_id", report.projectId());
                metadata.put("project_name", report.projectName());
                metadata.put("role_access", report.roleAccess());
                metadata.put("simulated", true);
                String documentUuid = UUID.nameUUIDFromBytes(
                        report.reportId().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                return new Document(documentUuid, report.searchableContent(), metadata);
            }).collect(Collectors.toList());

            List<Document> missing = withoutExistingDocuments(documents);
            if (missing.isEmpty()) {
                log.info("Qdrant 已有全部 {} 筆模擬公司日報，略過匯入", documents.size());
            } else {
                int written = addInBatches(missing);
                if (written == missing.size()) {
                    log.info("成功寫入 {} 筆模擬公司日報至 Qdrant 向量資料庫 (共 {} 筆)",
                            written, documents.size());
                } else {
                    log.error("模擬公司日報只寫入 {}/{} 筆：Embedding 額度持續不足，語意檢索會缺資料。"
                            + "請稍等一分鐘後重新啟動後端再匯入剩下的。", written, missing.size());
                }
            }
        } catch (HttpClientErrorException.TooManyRequests exception) {
            log.warn(
                    "Embedding quota reached during startup vector ingestion; remaining documents were skipped. "
                            + "The backend will continue, but semantic search may be incomplete.");
        }
    }

    /** 只回傳 Qdrant 裡還沒有的日報 (以固定的文件 ID 比對)；查詢本身失敗時視為全部都沒有。 */
    private List<Document> withoutExistingDocuments(List<Document> documents) {
        try {
            Set<String> existing = dailyReportsVectorStore.similaritySearch(SearchRequest.builder()
                            .query("日報")
                            .topK(documents.size() + 50)
                            .similarityThreshold(0.0)
                            .build())
                    .stream()
                    .map(Document::getId)
                    .collect(Collectors.toSet());
            return documents.stream().filter(document -> !existing.contains(document.getId())).toList();
        } catch (RuntimeException exception) {
            log.warn("無法確認 Qdrant 已有哪些日報，將全部重新寫入：{}", exception.getMessage());
            return documents;
        }
    }

    /** 小批寫入；某批被限流 (429) 就等一下重試，超過次數才放棄。回傳實際寫入的筆數。 */
    private int addInBatches(List<Document> documents) {
        int written = 0;
        for (int from = 0; from < documents.size(); from += EMBEDDING_BATCH_SIZE) {
            List<Document> batch = documents.subList(from, Math.min(from + EMBEDDING_BATCH_SIZE, documents.size()));
            boolean added = false;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS_PER_BATCH && !added; attempt++) {
                try {
                    dailyReportsVectorStore.add(batch);
                    added = true;
                } catch (HttpClientErrorException.TooManyRequests exception) {
                    log.warn("寫入日報時 Embedding 被限流 (第 {}/{} 次)，等待後重試",
                            attempt, MAX_ATTEMPTS_PER_BATCH);
                    if (attempt < MAX_ATTEMPTS_PER_BATCH && !pause(retryWaitMillis)) {
                        return written;
                    }
                }
            }
            if (!added) {
                return written;
            }
            written += batch.size();
            if (from + EMBEDDING_BATCH_SIZE < documents.size() && !pause(batchPauseMillis)) {
                return written;
            }
        }
        return written;
    }

    /** 等待指定毫秒；被中斷時回傳 false，呼叫端應停止。 */
    private static boolean pause(long millis) {
        if (millis <= 0) {
            return true;
        }
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private List<Document> loadKnowledgeDocuments() throws Exception {
        try (InputStream inputStream = getClass().getResourceAsStream("/Data/knowledge_docs.json")) {
            if (inputStream == null) {
                throw new IllegalStateException("未找到必要的 /Data/knowledge_docs.json 權威文件資料");
            }
            List<Map<String, Object>> documents =
                    objectMapper.readValue(inputStream, new TypeReference<>() {});
            return documents.stream().map(document -> {
                String documentId = getOrDefault(document, "document_id");
                String content = String.format("文件編號: %s\n標題: %s\n內容: %s",
                        documentId,
                        getOrDefault(document, "title"),
                        getOrDefault(document, "content"));
                Map<String, Object> metadata = new HashMap<>();
                metadata.put("document_id", documentId);
                metadata.put("title", getOrDefault(document, "title"));
                metadata.put("source_type", "knowledge_doc");
                metadata.put("role_access", resolveKnowledgeRoleAccess(documentId, document.get("role_access")));
                String uuid = java.util.UUID.nameUUIDFromBytes(
                        documentId.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
                return new Document(uuid, content, metadata);
            }).collect(Collectors.toList());
        }
    }

    /** 權威文件可見範圍：PUBLIC 所有員工、DEVELOPER 開發者與主管、MANAGER 僅主管。缺少時採最嚴格的 MANAGER。 */
    static String resolveKnowledgeRoleAccess(String documentId, Object value) {
        if (value == null || value.toString().isBlank()) {
            return "MANAGER";
        }
        String roleAccess = value.toString().trim().toUpperCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("PUBLIC", "DEVELOPER", "MANAGER").contains(roleAccess)) {
            throw new IllegalStateException(
                    "權威文件 " + documentId + " 的 role_access 不合法：" + value + "（只能是 PUBLIC、DEVELOPER、MANAGER）");
        }
        return roleAccess;
    }

    private String getOrDefault(Map<String, Object> map, String key) {
        Object val = map.get(key);
        return val != null ? val.toString() : "無";
    }
}