package com.example.demo.analytics;

import com.example.demo.analytics.StagnationService.Item;
import com.example.demo.analytics.StagnationService.Reason;
import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.DailyReportSqlRepository.TaskRow;
import com.example.demo.report.SupplementReportLoader;
import com.example.demo.report.TaskPriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StagnationServiceTests {

    private static final LocalDate AS_OF = LocalDate.parse("2026-11-27");

    private EmbeddedDatabase database;
    private StagnationService service;

    @BeforeEach
    void setUp() throws Exception {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        DailyReportSqlRepository repository = new DailyReportSqlRepository(database);
        new SupplementReportLoader(repository, true, "/Data/legacy_supplement_fixture.json").run();
        service = new StagnationService(repository);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private static TaskRow row(String date, String name, int progress, boolean blocked) {
        return new TaskRow("R-" + date, LocalDate.parse(date), name, progress,
                TaskPriority.MEDIUM, blocked, blocked ? "等待中" : null);
    }

    @Test
    void flagsATaskThatBarelyMovedAcrossSeveralReports() {
        List<Item> items = StagnationService.analyze("甲", List.of(
                row("2026-11-09", "整合登入流程", 30, false),
                row("2026-11-13", "整合登入流程", 30, false),
                row("2026-11-20", "持續整合登入流程", 35, false)), AS_OF);

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.reasons()).containsExactly(Reason.NO_PROGRESS);
            assertThat(item.appearances()).isEqualTo(3);
            assertThat(item.firstProgress()).isEqualTo(30);
            assertThat(item.lastProgress()).isEqualTo(35);
            assertThat(item.stagnantDays()).isEqualTo(18);
        });
    }

    @Test
    void doesNotFlagHealthyFinishedOrTooFewReports() {
        assertThat(StagnationService.analyze("甲", List.of(
                row("2026-11-09", "實作速率限制功能", 20, false),
                row("2026-11-13", "實作速率限制功能", 45, false),
                row("2026-11-19", "實作速率限制功能", 75, false)), AS_OF)).isEmpty();
        assertThat(StagnationService.analyze("甲", List.of(
                row("2026-11-09", "撰寫測試腳本", 10, false),
                row("2026-11-13", "撰寫測試腳本", 10, false),
                row("2026-11-19", "撰寫測試腳本", 100, false)), AS_OF)).isEmpty();
        assertThat(StagnationService.analyze("甲", List.of(
                row("2026-11-24", "調校切塊策略", 40, false),
                row("2026-11-27", "調校切塊策略", 40, false)), AS_OF)).isEmpty();
        assertThat(StagnationService.analyze("甲", List.of(
                row("2026-11-09", "整理檢查清單項目", 40, false),
                row("2026-11-10", "整理檢查清單項目", 40, false),
                row("2026-11-11", "整理檢查清單項目", 40, false)), AS_OF)).isEmpty();
    }

    @Test
    void flagsATaskBlockedInTheLastTwoReportsEvenWithFewReports() {
        List<Item> items = StagnationService.analyze("甲", List.of(
                row("2026-11-20", "串接外部驗證服務", 20, false),
                row("2026-11-24", "串接外部驗證服務", 40, true),
                row("2026-11-27", "串接外部驗證服務", 40, true)), AS_OF);

        assertThat(items).singleElement().satisfies(item -> {
            assertThat(item.reasons()).containsExactly(Reason.BLOCKED);
            assertThat(item.stagnantDays()).isEqualTo(3);
            assertThat(item.blockerNote()).isEqualTo("等待中");
        });
    }

    @Test
    void flagsALongRunningTaskThatIsCurrentlyBlockedEvenIfProgressLooksFine() {
        List<TaskRow> rows = List.of(
                row("2026-11-09", "設計報表匯出功能", 20, false),
                row("2026-11-13", "設計報表匯出功能", 50, false),
                row("2026-11-20", "設計報表匯出功能", 70, true));

        assertThat(StagnationService.analyze("甲", rows, AS_OF)).singleElement().satisfies(item -> {
            assertThat(item.reasons()).containsExactly(Reason.CURRENTLY_BLOCKED);
            assertThat(item.stagnantDays()).isEqualTo(7);
        });
        assertThat(StagnationService.analyze("甲", rows, AS_OF, 3)).isEmpty();
    }

    @Test
    void aSingleBlockedReportAloneIsNotEnough() {
        assertThat(StagnationService.analyze("甲", List.of(
                row("2026-11-26", "串接外部驗證服務", 20, true)), AS_OF)).isEmpty();
    }

    @Test
    void theNumberOfRequiredConditionsIsAdjustable() {
        List<TaskRow> twoFlatReports = List.of(
                row("2026-11-24", "調校切塊策略", 40, false),
                row("2026-11-27", "調校切塊策略", 40, false));

        assertThat(StagnationService.analyze("甲", twoFlatReports, AS_OF)).isEmpty();
        assertThat(StagnationService.analyze("甲", twoFlatReports, AS_OF, 1)).singleElement()
                .satisfies(item -> assertThat(item.reasons()).containsExactly(Reason.NO_PROGRESS));
    }

    @Test
    void theServiceReportsAndClampsTheConfiguredConditionCount() {
        DailyReportSqlRepository repository = new DailyReportSqlRepository(database);
        StagnationService strict = new StagnationService(repository);
        strict.setMinConditions(3);

        StagnationService.Report report = strict.detect("MANAGER", null, null, null);

        assertThat(report.minConditions()).isEqualTo(3);
        assertThat(report.items()).extracting(Item::author).containsExactly("陳大明", "黃雅婷");
        strict.setMinConditions(9);
        assertThat(strict.detect("MANAGER", null, null, null).minConditions()).isEqualTo(3);
        strict.setMinConditions(0);
        assertThat(strict.detect("MANAGER", null, null, null).minConditions()).isEqualTo(1);
        assertThat(service.detect("MANAGER", null, null, null).minConditions()).isEqualTo(2);
    }

    @Test
    void anExplicitPeriodOverridesTheDefaultTwentyOneDayWindow() {
        StagnationService.Report report = service.detect("MANAGER", null, null,
                LocalDate.parse("2026-11-12"), LocalDate.parse("2026-11-09"));

        assertThat(report.asOf()).isEqualTo(LocalDate.parse("2026-11-12"));
        assertThat(report.from()).isEqualTo(LocalDate.parse("2026-11-09"));
        assertThat(report.windowDays()).isEqualTo(4);
        // 只給基準日時仍然往前推 21 天
        assertThat(service.detect("MANAGER", null, null, LocalDate.parse("2026-11-12"), null).windowDays())
                .isEqualTo(StagnationService.WINDOW_DAYS);
    }

    @Test
    void managerSeesEveryoneWithBlockedItemsFirst() {
        StagnationService.Report report = service.detect("MANAGER", null, null, null);

        assertThat(report.asOf()).isEqualTo(AS_OF);
        assertThat(report.from()).isEqualTo(AS_OF.minusDays(20));
        assertThat(report.items()).extracting(Item::author)
                .containsExactly("陳大明", "黃雅婷", "李哲宇", "林小華");
        assertThat(report.items().get(0).reasons()).containsExactly(Reason.NO_PROGRESS, Reason.BLOCKED);
        assertThat(report.items().get(0).stagnantDays()).isEqualTo(18);
        assertThat(report.items()).extracting(Item::author).doesNotContain("張威廉");
    }

    @Test
    void employeeSeesOnlyTheirOwnAndCannotQuerySomeoneElse() {
        assertThat(service.detect("DEVELOPER", "林小華", null, null).items())
                .extracting(Item::author).containsOnly("林小華");
        assertThat(service.detect("DEVELOPER", "林小華", "林小華", null).items()).hasSize(1);
        assertThat(service.detect("DEVELOPER", "黃雅婷", null, null).items())
                .isNotEmpty()
                .extracting(Item::author).containsOnly("黃雅婷");

        assertThatThrownBy(() -> service.detect("DEVELOPER", "林小華", "陳大明", null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.detect("DEVELOPER", "黃雅婷", "林小華", null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.detect("DEVELOPER", null, null, null))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.detect("GUEST", "林小華", null, null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void returnsAnEmptyReportWhenThereIsNoData() {
        StagnationService.Report report = service.detect("MANAGER", null, "不存在的人", null);

        assertThat(report.asOf()).isNull();
        assertThat(report.items()).isEmpty();
    }
}
