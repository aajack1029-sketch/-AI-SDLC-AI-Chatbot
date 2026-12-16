package com.example.demo;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DailyStatusIntentRulesTests {

    @Test
    void recognizesTeamDailyReportSummariesWithoutConfusingHandoverRequests() {
        assertThat(DailyStatusIntentRules.isTeamReportSummaryRequest("請整理本週團隊的工作日報摘要。"))
                .isTrue();
        assertThat(DailyStatusIntentRules.isTeamReportSummaryRequest("請整理小王的待交接清單。"))
                .isFalse();
    }

    @Test
    void recognizesGroupProgressRequestsWithoutAQuotedAuthor() {
        assertThat(DailyStatusIntentRules.isTeamProgressRequest("各位同仁的工作進度"))
                .isTrue();
        assertThat(DailyStatusIntentRules.isTeamProgressRequest("大家目前的任務完成度如何？"))
                .isTrue();
        assertThat(DailyStatusIntentRules.isTeamProgressRequest("林小華的工作進度"))
                .isFalse();
    }

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final List<String> AUTHORS = List.of("黃雅婷", "林小華");

    @Test
    void recognizesAKnownPersonsProgressOnAGivenDay() {
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "黃雅婷在 12/09 的「驗證新進帳號 Firebase 權限」進度是多少？", AUTHORS, TODAY)).isTrue();
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "林小華昨天的任務卡在哪裡？", AUTHORS, TODAY)).isTrue();
    }

    @Test
    void doesNotTreatOtherQuestionsAsAPersonDayProgressRequest() {
        // 沒有已知同仁
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "新進帳號在 12/09 的進度是多少？", AUTHORS, TODAY)).isFalse();
        // 沒有日期
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "黃雅婷的進度是多少？", AUTHORS, TODAY)).isFalse();
        // 沒有進度或卡關的字眼：新人導引問題維持原本的判斷
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "黃雅婷 12/09 報到要找誰？", AUTHORS, TODAY)).isFalse();
        // 同時要部署 SOP 或環境文件的混合問題：交給意圖分類，才能同時查文件與日報
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "請提供 X 專案測試機部署 SOP，並整理林小華 10/22 的日報進度。", AUTHORS, TODAY)).isFalse();
        // 對照：拿掉 SOP 字眼就是單純的日報進度問題
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(
                "請整理林小華 10/22 的日報進度。", AUTHORS, TODAY)).isTrue();
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest(null, AUTHORS, TODAY)).isFalse();
        assertThat(DailyStatusIntentRules.isPersonDayProgressRequest("黃雅婷 12/09 進度", null, TODAY)).isFalse();
    }
}
