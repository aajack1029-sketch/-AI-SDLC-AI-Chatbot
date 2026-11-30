package com.example.demo.report;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Step 5b：啟動時把舊的展示資料退場 (已存在的資料庫不會因為 JSON 檔案刪掉就自動消失)：
 * <ul>
 *   <li>舊的 20 份「模擬補充日報」(report_id 以 {@code REP-SIM-} 開頭，只在 SQL)；</li>
 *   <li>虛構的「主管日報」REP-MOCK-MANAGER-20261102-01 (SQL 與向量庫各一份)。</li>
 * </ul>
 * 可重複執行 (找不到就略過)；以 {@code app.data.retire-legacy-mock=false} 關閉。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LegacyMockRetirer implements CommandLineRunner {

    static final String LEGACY_SUPPLEMENT_PREFIX = "REP-SIM-";
    static final String FICTIONAL_MANAGER_REPORT_ID = "REP-MOCK-MANAGER-20261102-01";

    private final DailyReportSqlRepository repository;
    private final VectorStore dailyReportsVectorStore;
    private final boolean enabled;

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

    /** @return 從 SQL 刪除的日報數 (向量庫刪除失敗只記警告，不影響啟動) */
    int retire() {
        if (!enabled) {
            return 0;
        }
        int removed = repository.deleteReportsByIdPrefix(LEGACY_SUPPLEMENT_PREFIX);
        if (repository.deleteReport(FICTIONAL_MANAGER_REPORT_ID)) {
            removed++;
        }
        try {
            dailyReportsVectorStore.delete(new FilterExpressionBuilder()
                    .eq("report_id", FICTIONAL_MANAGER_REPORT_ID).build());
        } catch (RuntimeException e) {
            log.warn("無法從向量庫移除虛構主管日報 ({})：{}", FICTIONAL_MANAGER_REPORT_ID, e.getMessage());
        }
        if (removed > 0) {
            log.info("已退場 {} 份舊的模擬日報 (REP-SIM-* 與虛構主管日報)", removed);
        }
        return removed;
    }
}
