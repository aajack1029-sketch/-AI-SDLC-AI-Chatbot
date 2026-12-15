package com.example.demo;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class QueryDatesTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);

    @Test
    void readsTheCommonWaysOfWritingOneDate() {
        assertThat(QueryDates.singleDate("請整理出 10/05 當天所有同仁的工作日報摘要。", TODAY)).contains(LocalDate.of(2026, 10, 5));
        assertThat(QueryDates.singleDate("2026-10-05 的日報", TODAY)).contains(LocalDate.of(2026, 10, 5));
        assertThat(QueryDates.singleDate("10月5日大家做了什麼", TODAY)).contains(LocalDate.of(2026, 10, 5));
        assertThat(QueryDates.singleDate("2025/3/7 全部日報", TODAY)).contains(LocalDate.of(2025, 3, 7));
    }

    @Test
    void aDateInTheFutureOfTodayMeansLastYear() {
        assertThat(QueryDates.singleDate("12/25 的日報", TODAY)).contains(LocalDate.of(2025, 12, 25));
    }

    @Test
    void zeroOrSeveralDatesGiveNothing() {
        assertThat(QueryDates.singleDate("整理本週團隊日報", TODAY)).isEmpty();
        assertThat(QueryDates.singleDate("10/05 到 10/07 所有人的進度", TODAY)).isEmpty();
        assertThat(QueryDates.singleDate("13/45 的日報", TODAY)).isEmpty();
        assertThat(QueryDates.singleDate(null, TODAY)).isEmpty();
    }

    @Test
    void aRangeGivesBothEndsInOrderEvenWithoutSpaces() {
        assertThat(QueryDates.dates("分析第二週（10/05 - 10/07）的進度", TODAY))
                .containsExactly(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 7));
        assertThat(QueryDates.dates("10/07~10/05 的進度", TODAY))
                .containsExactly(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 7));
        assertThat(QueryDates.dates("10/05-10/07", TODAY))
                .containsExactly(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 7));
        assertThat(QueryDates.dates("沒有日期", TODAY)).isEmpty();
    }

    @Test
    void readsTodayYesterdayAndTheDayBeforeYesterday() {
        assertThat(QueryDates.relativeDay("陳大明今天完成什麼？", TODAY)).contains(TODAY);
        assertThat(QueryDates.relativeDay("陳大明昨天完成了哪些工作？", TODAY)).contains(TODAY.minusDays(1));
        assertThat(QueryDates.relativeDay("前天的日報", TODAY)).contains(TODAY.minusDays(2));
    }

    @Test
    void ignoresRelativeDayWordsThatAreMissingOrConflicting() {
        assertThat(QueryDates.relativeDay("整理本週團隊日報", TODAY)).isEmpty();
        assertThat(QueryDates.relativeDay("昨天和今天的進度", TODAY)).isEmpty();
        assertThat(QueryDates.relativeDay(null, TODAY)).isEmpty();
    }
}
