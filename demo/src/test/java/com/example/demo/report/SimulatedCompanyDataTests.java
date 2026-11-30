package com.example.demo.report;

import com.example.demo.analytics.StagnationService;
import com.example.demo.analytics.StagnationService.Item;
import com.example.demo.analytics.StagnationService.Reason;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.io.InputStream;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Step 5b：隨程式附上的「AI 模擬公司日報」(simulated_company_reports.json) 的內容檢查。 */
class SimulatedCompanyDataTests {

    private static final String RESOURCE = "/Data/simulated_company_reports.json";

    private EmbeddedDatabase database;
    private DailyReportSqlRepository repository;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new DailyReportSqlRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private List<Map<String, Object>> reports() throws Exception {
        try (InputStream in = getClass().getResourceAsStream(RESOURCE)) {
            return new ObjectMapper().readValue(in, new TypeReference<>() {});
        }
    }

    @Test
    void everyReportIsAWeekdayDeveloperReportMarkedAsSimulatedWithUniqueIds() throws Exception {
        List<Map<String, Object>> reports = reports();
        Set<String> ids = new HashSet<>();

        for (Map<String, Object> report : reports) {
            LocalDate date = LocalDate.parse((String) report.get("date"));
            assertThat(date).isBetween(LocalDate.parse("2026-11-03"), LocalDate.parse("2026-11-27"));
            assertThat(date.getDayOfWeek()).isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
            assertThat(report.get("role_access")).isEqualTo("DEVELOPER");
            assertThat((String) report.get("project")).endsWith("（AI 模擬資料）");
            assertThat((List<?>) report.get("tasks")).isNotEmpty();
            assertThat(ids.add((String) report.get("report_id"))).as("重複的 report_id").isTrue();
        }
        assertThat(reports).hasSize(89);
    }

    @Test
    void leaveDaysHaveNoReportAndEveryoneElseReportsEveryWorkday() throws Exception {
        Map<String, Set<String>> datesByAuthor = new TreeMap<>();
        for (Map<String, Object> report : reports()) {
            datesByAuthor.computeIfAbsent((String) report.get("author"), key -> new TreeSet<>())
                    .add((String) report.get("date"));
        }

        assertThat(datesByAuthor.keySet()).containsExactlyInAnyOrder("陳大明", "林小華", "張威廉", "黃雅婷", "李哲宇");
        assertThat(datesByAuthor.get("陳大明")).doesNotContain("2026-11-12").contains("2026-11-11", "2026-11-13");
        assertThat(datesByAuthor.get("黃雅婷")).doesNotContain("2026-11-04", "2026-11-27");
        // 19 個工作日，各自扣掉請假日
        assertThat(datesByAuthor.get("陳大明")).hasSize(18);
        assertThat(datesByAuthor.get("林小華")).hasSize(18);
        assertThat(datesByAuthor.get("張威廉")).hasSize(18);
        assertThat(datesByAuthor.get("李哲宇")).hasSize(18);
        assertThat(datesByAuthor.get("黃雅婷")).hasSize(17);
    }

    @Test
    void taskNamesOfOnePersonNeverMergeIntoEachOther() throws Exception {
        Map<String, Set<String>> namesByAuthor = new TreeMap<>();
        for (Map<String, Object> report : reports()) {
            for (Object task : (List<?>) report.get("tasks")) {
                namesByAuthor.computeIfAbsent((String) report.get("author"), key -> new TreeSet<>())
                        .add((String) ((Map<?, ?>) task).get("task_name"));
            }
        }

        namesByAuthor.forEach((author, names) -> {
            List<String> list = List.copyOf(names);
            for (int a = 0; a < list.size(); a++) {
                for (int b = a + 1; b < list.size(); b++) {
                    assertThat(HandoverService.similar(list.get(a), list.get(b)))
                            .as(author + "：" + list.get(a) + " vs " + list.get(b)).isFalse();
                }
            }
        });
    }

    @Test
    void stagnationOnTheSimulatedCompanyShowsTheDesignedScenarios() throws Exception {
        new SupplementReportLoader(repository, true).run();
        StagnationService service = new StagnationService(repository);

        StagnationService.Report report = service.detect("MANAGER", null, null, null);

        assertThat(report.asOf()).isEqualTo(LocalDate.parse("2026-11-27"));
        assertThat(report.items()).extracting(Item::author)
                .containsExactly("陳大明", "黃雅婷", "李哲宇", "林小華", "張威廉");
        assertThat(report.items().get(0).reasons()).containsExactly(Reason.NO_PROGRESS, Reason.BLOCKED);
        assertThat(report.items().get(0).stagnantDays()).isEqualTo(18);
        assertThat(report.items().get(2).reasons()).containsExactly(Reason.NO_PROGRESS);
        assertThat(report.items().get(4).reasons()).containsExactly(Reason.CURRENTLY_BLOCKED);
        assertThat(report.items().get(4).taskName()).isEqualTo("整理 API 文件");
        // 完成的任務與「卡關後已解除」的任務不會被誤判
        assertThat(report.items()).extracting(Item::taskName)
                .doesNotContain("串接外部驗證服務", "重構儀表板圖表元件", "建立 RAG 評測腳本");
    }
}
