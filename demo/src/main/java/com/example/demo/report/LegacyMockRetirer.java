package com.example.demo.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Step 5b：啟動時把舊的展示資料退場 (已存在的資料庫不會因為 JSON 檔案刪掉就自動消失)：
 * 舊 mock_daily_reports.json 中的日報，以及虛構的主管日報。
 * 可重複執行 (找不到就略過)；以 {@code app.data.retire-legacy-mock=false} 關閉。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LegacyMockRetirer implements CommandLineRunner {

    static final String LEGACY_SUPPLEMENT_PREFIX = "REP-SIM-";
    static final String FICTIONAL_MANAGER_REPORT_ID = "REP-MOCK-MANAGER-20261102-01";
    private static final String LEGACY_REPORTS_RESOURCE = "/Data/mock_daily_reports.json";

    private final DailyReportSqlRepository repository;
    private final VectorStore dailyReportsVectorStore;
    private final boolean enabled;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public LegacyMockRetirer(
            DailyReportSqlRepository repository,
            @Qualifier("dailyReportsVectorStore") VectorStore dailyReportsVectorStore,
            @Value("${app.data.retire-legacy-mock:true}") boolean enabled) {
        this.repository = repository;
        this.dailyReportsVectorStore = dailyReportsVectorStore;
        this.enabled = enabled;
    }

    @Override
    public void run(String... args) {
        retire();
    }

    /** @return 從 SQL 刪除的日報數 */
    int retire() {
        if (!enabled) {
            return 0;
        }
        List<String> legacyIds = readLegacyReportIds();
        int removed = repository.deleteReportsByIdPrefix(LEGACY_SUPPLEMENT_PREFIX);
        for (String reportId : legacyIds) {
            if (repository.deleteReport(reportId)) {
                removed++;
            }
        }
        if (repository.deleteReport(FICTIONAL_MANAGER_REPORT_ID)) {
            removed++;
        }

        LinkedHashSet<String> staleDocumentIds = new LinkedHashSet<>();
        legacyIds.forEach(reportId -> staleDocumentIds.add(documentId(reportId)));
        staleDocumentIds.add(documentId(FICTIONAL_MANAGER_REPORT_ID));
        try {
            if (!staleDocumentIds.isEmpty()) {
                dailyReportsVectorStore.delete(new ArrayList<>(staleDocumentIds));
            }
            dailyReportsVectorStore.delete(new FilterExpressionBuilder()
                    .eq("report_id", FICTIONAL_MANAGER_REPORT_ID).build());
        } catch (RuntimeException exception) {
            throw new IllegalStateException("無法從 Qdrant 清除舊版模擬日報，已停止啟動以避免資料不一致",
                    exception);
        }
        if (removed > 0) {
            log.info("已退場 {} 份舊版模擬日報與虛構主管日報", removed);
        }
        return removed;
    }

    private List<String> readLegacyReportIds() {
        try (InputStream input = getClass().getResourceAsStream(LEGACY_REPORTS_RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("找不到舊資料清理清單 " + LEGACY_REPORTS_RESOURCE);
            }
            JsonNode reports = objectMapper.readTree(input);
            if (reports == null || !reports.isArray()) {
                throw new IllegalStateException(LEGACY_REPORTS_RESOURCE + " 必須是 JSON 陣列");
            }
            LinkedHashSet<String> ids = new LinkedHashSet<>();
            for (JsonNode report : reports) {
                JsonNode id = report.get("report_id");
                if (id == null || !id.isTextual() || id.asText().isBlank()) {
                    throw new IllegalStateException("舊版日報缺少 report_id，無法安全清理");
                }
                ids.add(id.asText().trim());
            }
            return List.copyOf(ids);
        } catch (IOException exception) {
            throw new IllegalStateException("無法讀取舊版日報清理清單 " + LEGACY_REPORTS_RESOURCE, exception);
        }
    }

    private static String documentId(String reportId) {
        return UUID.nameUUIDFromBytes(reportId.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
