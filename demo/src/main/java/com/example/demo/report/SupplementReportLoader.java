package com.example.demo.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 啟動時匯入「模擬補充日報」(Step 4a)：任務與基本資料放在同一個檔案，只進 SQL (供停滯偵測與統計使用)，
 * 不進 Qdrant，也不呼叫 Gemini。原有的 72 份日報不受影響；重複匯入以 report_id 覆寫。
 */
@Slf4j
@Component
public class SupplementReportLoader implements CommandLineRunner {

    private final DailyReportSqlRepository repository;
    private final boolean enabled;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public SupplementReportLoader(
            DailyReportSqlRepository repository,
            @Value("${app.sql.import-supplement:true}") boolean enabled) {
        this.repository = repository;
        this.enabled = enabled;
    }

    @Override
    public void run(String... args) throws Exception {
        if (!enabled) {
            log.info("已停用模擬補充日報匯入 (app.sql.import-supplement=false)");
            return;
        }
        try (InputStream in = getClass().getResourceAsStream("/Data/mock_daily_supplement.json")) {
            if (in == null) {
                log.warn("找不到 /Data/mock_daily_supplement.json，略過模擬補充日報匯入");
                return;
            }
            log.info("已匯入 {} 份模擬補充日報 (僅 SQL)", load(in));
        }
    }

    int load(InputStream json) throws IOException {
        List<Map<String, Object>> reports = objectMapper.readValue(json, new TypeReference<>() {});
        int imported = 0;
        for (Map<String, Object> report : reports) {
            List<StructuredTask> tasks = new ArrayList<>();
            if (report.get("tasks") instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> map) {
                        tasks.add(new StructuredTask(
                                String.valueOf(map.get("task_name")),
                                map.get("progress_percent") instanceof Number n ? n.intValue() : 0,
                                priority(map.get("priority")),
                                Boolean.TRUE.equals(map.get("blocked")),
                                map.get("blocker_note") == null ? null : map.get("blocker_note").toString()));
                    }
                }
            }
            repository.save(new StructuredReport(
                    String.valueOf(report.get("report_id")),
                    LocalDate.parse(String.valueOf(report.get("date"))),
                    String.valueOf(report.get("author")),
                    report.get("role") == null ? null : report.get("role").toString(),
                    report.get("project") == null ? null : report.get("project").toString(),
                    String.valueOf(report.get("role_access")),
                    tasks));
            imported++;
        }
        return imported;
    }

    private static TaskPriority priority(Object value) {
        try {
            return value == null ? TaskPriority.MEDIUM : TaskPriority.valueOf(value.toString().trim().toUpperCase());
        } catch (IllegalArgumentException exception) {
            return TaskPriority.MEDIUM;
        }
    }
}
