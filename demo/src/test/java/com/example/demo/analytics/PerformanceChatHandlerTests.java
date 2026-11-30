package com.example.demo.analytics;

import com.example.demo.ChatStatus;
import com.example.demo.analytics.PerformanceService.Series;
import com.example.demo.analytics.PerformanceService.Trend;
import com.example.demo.analytics.PerformanceService.WeekPoint;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PerformanceChatHandlerTests {

    private static final LocalDate W1 = LocalDate.parse("2026-11-16");
    private static final LocalDate W2 = LocalDate.parse("2026-11-23");

    private final PerformanceService service = mock(PerformanceService.class);
    private final DailyReportSqlRepository repository = mock(DailyReportSqlRepository.class);
    private final PerformanceChatHandler handler =
            new PerformanceChatHandler(service, repository, mock(AuthorResolver.class));

    private static Trend trend() {
        Series chen = new Series("陳大明", List.of(
                new WeekPoint(W1, 1, 2, 1, 0, 67.5, 50.0),
                new WeekPoint(W2, 2, 3, 0, 2, 36.7, 0.0)));
        Series lin = new Series("林小華", List.of(
                new WeekPoint(W1, 1, 2, 1, 0, 60.0, 50.0),
                new WeekPoint(W2, 0, 0, 0, 0, null, null)));
        Series team = new Series("全部同仁", List.of(
                new WeekPoint(W1, 2, 4, 2, 0, 63.8, 50.0),
                new WeekPoint(W2, 2, 3, 0, 2, 36.7, 0.0)));
        return new Trend(LocalDate.parse("2026-11-27"), W1, List.of(W1, W2), List.of(chen, lin), team);
    }

    @Test
    void formatsTheLatestWeekPerPersonWithTheChangeFromLastWeek() {
        String text = PerformanceChatHandler.format(trend());

        assertThat(text).contains(
                "本週為 2026-11-23 ～ 2026-11-29",
                "・全部同仁：日報 2 份、任務 3 項、完成 0 項（0%）、卡關 2 項、平均進度 36.7%（較上週 -27.1）",
                "・陳大明：日報 2 份、任務 3 項、完成 0 項（0%）、卡關 2 項、平均進度 36.7%（較上週 -30.8）",
                "・林小華：本週沒有日報",
                "「進度趨勢」面板", "回報量而非產出量");
    }

    @Test
    void passesTheMentionedColleagueAndMapsPermissionErrors() {
        when(repository.findAuthors()).thenReturn(List.of("陳大明", "林小華"));
        when(service.weekly("MANAGER", null, "陳大明", null, null)).thenReturn(trend());
        when(service.weekly("DEVELOPER", "林小華", "陳大明", null, null))
                .thenThrow(new AccessDeniedException("員工只能查詢自己的進度趨勢。"));

        assertThat(handler.handle("陳大明的每週進度", "MANAGER", null).status()).isEqualTo(ChatStatus.SUCCESS);
        PerformanceChatHandler.Reply denied = handler.handle("陳大明的每週進度", "DEVELOPER", "林小華");
        assertThat(denied.status()).isEqualTo(ChatStatus.RBAC_DENIED);
    }

    @Test
    void reportsWhenThereIsNoData() {
        assertThat(PerformanceChatHandler.format(new Trend(null, null, List.of(), List.of(), null)))
                .contains("沒有可分析的日報資料");
    }

    @Test
    void showsTheWeightedVolumeAndExplainsTheCoefficientsWhenTheyAreAvailable() {
        Series chen = new Series("陳大明", List.of(
                new WeekPoint(W1, 1, 2, 1, 0, 67.5, 50.0, 2.5, 61.0),
                new WeekPoint(W2, 2, 3, 0, 2, 36.7, 0.0, 4.6, 36.1)));
        Trend trend = new Trend(LocalDate.parse("2026-11-27"), W1, List.of(W1, W2), List.of(chen), null,
                new MetricWeights(1.5, 1.0, 0.7, 1.2));

        String text = PerformanceChatHandler.format(trend);

        assertThat(text).contains(
                "平均進度 36.7%（較上週 -30.8）；加權回報量 4.6、加權平均進度 36.1%",
                "高 1.5／中 1／低 0.7", "再乘 1.2", "不是績效評分");
    }

    @Test
    void omitsTheWeightedPartForPointsWithoutWeightedValues() {
        assertThat(PerformanceChatHandler.format(trend())).doesNotContain("加權回報量 ");
        assertThat(PerformanceChatHandler.weightNote(null)).isEmpty();
    }
}
