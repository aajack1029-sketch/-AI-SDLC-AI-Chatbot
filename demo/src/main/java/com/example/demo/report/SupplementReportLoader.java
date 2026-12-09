package com.example.demo.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * 啟動時匯入「AI 模擬公司日報」(Step 4a 起，Step 5b 換成擴充版 {@code /Data/simulated_company_reports.json})：
 * 與向量載入器共用同一份結構化資料，確保 SQL 統計與 Qdrant 語意文件一致；不呼叫 Gemini。
 * 原有的基準日報不受影響；重複匯入以 report_id 覆寫。
 */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 2)
public class SupplementReportLoader implements CommandLineRunner {

    static final String DEFAULT_RESOURCE = "/Data/simulated_company_reports.json";

    private final DailyReportSqlRepository repository;
    private final boolean enabled;
    private final String resourcePath;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public SupplementReportLoader(
            DailyReportSqlRepository repository,
            @Value("${app.sql.import-supplement:true}") boolean enabled) {
        this(repository, enabled, DEFAULT_RESOURCE);
    }

    /** 指定資料檔 (測試用：固定使用一份不會隨展示資料變動的測試資料)。 */
    public SupplementReportLoader(DailyReportSqlRepository repository, boolean enabled, String resourcePath) {
        this.repository = repository;
        this.enabled = enabled;
        this.resourcePath = resourcePath;
    }

    @Override
    public void run(String... args) throws Exception {
        if (!enabled) {
            log.info("已停用模擬日報匯入 (app.sql.import-supplement=false)");
            return;
        }
        try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
            if (in == null) {
                log.warn("找不到 {}，略過模擬日報匯入", resourcePath);
                return;
            }
            log.info("已匯入 {} 份 AI 模擬日報 (僅 SQL)", load(in));
        }
    }

    int load(InputStream json) throws IOException {
        List<SimulatedCompanyReportDataset.Entry> reports = SimulatedCompanyReportDataset.read(json, objectMapper);
        int imported = 0;
        for (SimulatedCompanyReportDataset.Entry report : reports) {
            repository.save(report.toStructuredReport());
            imported++;
        }
        return imported;
    }
}
