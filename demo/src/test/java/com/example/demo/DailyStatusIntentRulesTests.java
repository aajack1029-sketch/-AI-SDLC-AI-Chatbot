package com.example.demo;

import org.junit.jupiter.api.Test;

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
}
