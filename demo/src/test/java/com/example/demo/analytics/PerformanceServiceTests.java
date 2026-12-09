package com.example.demo.analytics;

import com.example.demo.analytics.PerformanceService.Series;
import com.example.demo.analytics.PerformanceService.Trend;
import com.example.demo.analytics.PerformanceService.WeekPoint;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PerformanceServiceTests {

    private static final LocalDate AS_OF = LocalDate.parse("2026-11-27"); // 週五

    private EmbeddedDatabase database;
    private PerformanceService service;

    @BeforeEach
    void setUp() throws Exception {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        DailyReportSqlRepository repository = new DailyReportSqlRepository(database);
        new SupplementReportLoader(repository, true, "/Data/legacy_supplement_fixture.json").run();
        service = new PerformanceService(repository);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private static Series seriesOf(Trend trend, String author) {
        return trend.series().stream().filter(s -> s.author().equals(author)).findFirst().orElseThrow();
    }

    @Test
    void computesWeeklyMetricsFromTheReportsInEachMondayToSundayWeek() {
        Trend trend = service.weekly("MANAGER", null, "陳大明", 3, AS_OF);

        assertThat(trend.weekStarts()).containsExactly(
                LocalDate.parse("2026-11-09"), LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-23"));
        assertThat(trend.from()).isEqualTo(LocalDate.parse("2026-11-09"));
        assertThat(trend.team()).isNull();
        List<WeekPoint> weeks = seriesOf(trend, "陳大明").weeks();

        // 11/09、11/13 兩份日報：任務 4 項、完成 1 項、平均 (30+100+30+60)/4 = 55
        // 加權 (高 1.5／中 1.0／低 0.7)：1.5+0.7+1.5+1.0 = 4.7；加權平均進度 220/4.7 = 46.8
        assertThat(weeks.get(0)).isEqualTo(new WeekPoint(
                LocalDate.parse("2026-11-09"), 2, 4, 1, 0, 55.0, 25.0, 4.7, 46.8));
        assertThat(weeks.get(1)).isEqualTo(new WeekPoint(
                LocalDate.parse("2026-11-16"), 1, 2, 1, 0, 67.5, 50.0, 2.5, 61.0));
        // 11/24、11/27：任務 3 項、完成 0、卡關 2 (SSO 兩次)，平均 (35+35+40)/3 = 36.7
        // 加權：SSO 高優先且卡關 1.5×1.2 = 1.8 兩次，加上中優先 1.0 = 4.6；加權平均進度 166/4.6 = 36.1
        assertThat(weeks.get(2)).isEqualTo(new WeekPoint(
                LocalDate.parse("2026-11-23"), 2, 3, 0, 2, 36.7, 0.0, 4.6, 36.1));
    }

    @Test
    void weightsAreExposedAndDefaultToTheProposedCoefficients() {
        Trend trend = service.weekly("MANAGER", null, "陳大明", 3, AS_OF);

        assertThat(trend.weights()).isEqualTo(new MetricWeights(1.5, 1.0, 0.7, 1.2));
        assertThat(service.weights()).isEqualTo(MetricWeights.DEFAULT);
    }

    @Test
    void theCoefficientsCanBeChangedAndAreClampedToASaneRange() {
        service.configureWeights(2.0, 1.0, 0.5, 1.0);

        List<WeekPoint> weeks = seriesOf(service.weekly("MANAGER", null, "陳大明", 3, AS_OF), "陳大明").weeks();
        // 第一週：2.0+0.5+2.0+1.0 = 5.5；沒有卡關加成 (×1.0)；第三週：2.0+2.0+1.0 = 5.0
        assertThat(weeks.get(0).weightedVolume()).isEqualTo(5.5);
        assertThat(weeks.get(2).weightedVolume()).isEqualTo(5.0);
        // 加權不影響原本的未加權指標
        assertThat(weeks.get(0).avgProgress()).isEqualTo(55.0);

        service.configureWeights(99, -3, 0, Double.NaN);
        assertThat(service.weights()).isEqualTo(new MetricWeights(5.0, 0.1, 0.1, 1.0));
    }

    @Test
    void weeksWithoutReportsHaveNoWeightedValues() {
        List<WeekPoint> weeks = seriesOf(service.weekly("MANAGER", null, "黃雅婷", 4, AS_OF), "黃雅婷").weeks();

        assertThat(weeks.get(0).weightedVolume()).isZero();
        assertThat(weeks.get(0).weightedAvgProgress()).isNull();
    }

    @Test
    void theTeamWeightedVolumeIsTheSumOfEveryone() {
        Trend trend = service.weekly("MANAGER", null, null, 3, AS_OF);

        for (int week = 0; week < 3; week++) {
            int index = week;
            double sum = trend.series().stream().mapToDouble(s -> s.weeks().get(index).weightedVolume()).sum();
            assertThat(trend.team().weeks().get(week).weightedVolume()).isCloseTo(sum, org.assertj.core.data.Offset.offset(0.3));
        }
    }

    @Test
    void weeksWithoutReportsStayInTheSeriesWithEmptyValues() {
        Trend trend = service.weekly("MANAGER", null, "黃雅婷", 4, AS_OF);

        List<WeekPoint> weeks = seriesOf(trend, "黃雅婷").weeks();
        assertThat(weeks).hasSize(4);
        assertThat(weeks.get(0).weekStart()).isEqualTo(LocalDate.parse("2026-11-02"));
        assertThat(weeks.get(0).taskCount()).isZero();
        assertThat(weeks.get(0).avgProgress()).isNull();
        assertThat(weeks.get(0).completionPercent()).isNull();
    }

    @Test
    void managerGetsEveryAuthorPlusATeamTotalThatMatchesTheSum() {
        Trend trend = service.weekly("MANAGER", null, null, 3, AS_OF);

        assertThat(trend.series()).extracting(Series::author)
                .containsExactlyInAnyOrder("陳大明", "林小華", "張威廉", "黃雅婷", "李哲宇");
        assertThat(trend.team()).isNotNull();
        assertThat(trend.team().author()).isEqualTo("全部同仁");
        for (int week = 0; week < 3; week++) {
            int index = week;
            assertThat(trend.team().weeks().get(week).taskCount())
                    .isEqualTo(trend.series().stream().mapToInt(s -> s.weeks().get(index).taskCount()).sum());
            assertThat(trend.team().weeks().get(week).reportCount())
                    .isEqualTo(trend.series().stream().mapToInt(s -> s.weeks().get(index).reportCount()).sum());
        }
    }

    @Test
    void employeeSeesOnlyThemselvesAndCannotQuerySomeoneElse() {
        Trend own = service.weekly("DEVELOPER", "林小華", null, 3, AS_OF);

        assertThat(own.series()).extracting(Series::author).containsExactly("林小華");
        assertThat(own.team()).isNull();
        Trend dev5Trend = service.weekly("DEVELOPER", "黃雅婷", null, 3, AS_OF);
        assertThat(dev5Trend.series()).extracting(Series::author).containsExactly("黃雅婷");
        assertThat(dev5Trend.team()).isNull();
        assertThatThrownBy(() -> service.weekly("DEVELOPER", "林小華", "陳大明", 3, AS_OF))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.weekly("DEVELOPER", "黃雅婷", "林小華", 3, AS_OF))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.weekly("DEVELOPER", null, null, 3, AS_OF))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.weekly("GUEST", "林小華", null, 3, AS_OF))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void validatesTheNumberOfWeeksAndHandlesNoData() {
        assertThatThrownBy(() -> service.weekly("MANAGER", null, null, 0, AS_OF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.weekly("MANAGER", null, null, PerformanceService.MAX_WEEKS + 1, AS_OF))
                .isInstanceOf(IllegalArgumentException.class);

        Trend empty = service.weekly("MANAGER", null, "不存在的人", null, null);
        assertThat(empty.asOf()).isNull();
        assertThat(empty.series()).isEmpty();
    }

    @Test
    void defaultsToEightWeeksAnchoredOnTheLatestReport() {
        Trend trend = service.weekly("DEVELOPER", "張威廉", null, null, null);

        assertThat(trend.weekStarts()).hasSize(PerformanceService.DEFAULT_WEEKS);
        assertThat(trend.asOf()).isEqualTo(LocalDate.parse("2026-11-25"));
        assertThat(trend.weekStarts().get(PerformanceService.DEFAULT_WEEKS - 1))
                .isEqualTo(LocalDate.parse("2026-11-23"));
    }

    @Test
    void blockedCountIgnoresFinishedTasksAndMondayStartsTheWeek() {
        List<TaskRow> rows = List.of(
                new TaskRow("A", LocalDate.parse("2026-11-22"), "舊任務", 100, TaskPriority.LOW, true, "x"), // 週日 → 上一週
                new TaskRow("B", LocalDate.parse("2026-11-23"), "新任務", 40, TaskPriority.LOW, true, "x"));

        Map<LocalDate, PerformanceService.Acc> perWeek = PerformanceService.accumulate(
                rows, List.of(LocalDate.parse("2026-11-16"), LocalDate.parse("2026-11-23")));

        assertThat(perWeek.get(LocalDate.parse("2026-11-16")).done).isEqualTo(1);
        assertThat(perWeek.get(LocalDate.parse("2026-11-16")).blocked).isZero();
        assertThat(perWeek.get(LocalDate.parse("2026-11-23")).blocked).isEqualTo(1);
    }
}
