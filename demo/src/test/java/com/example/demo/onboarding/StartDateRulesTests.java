package com.example.demo.onboarding;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class StartDateRulesTests {

    @Test
    void weekendsRollForwardToMondayAndWeekdaysStay() {
        assertThat(StartDateRules.nextWorkday(LocalDate.parse("2026-11-28"))).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(StartDateRules.nextWorkday(LocalDate.parse("2026-11-29"))).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(StartDateRules.nextWorkday(LocalDate.parse("2026-11-30"))).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(StartDateRules.nextWorkday(LocalDate.parse("2026-12-04"))).isEqualTo(LocalDate.parse("2026-12-04"));
    }

    @Test
    void recognisesRequestsToListPendingStartDates() {
        assertThat(StartDateRules.isListRequest("待核准的到職日")).isTrue();
        assertThat(StartDateRules.isListRequest("新人到職日提案")).isTrue();
        assertThat(StartDateRules.isListRequest("幫我審核新人的到職日")).isTrue();
        assertThat(StartDateRules.isListRequest("有哪些到職日需要核准")).isTrue();
    }

    @Test
    void ordinaryQuestionsAboutOnboardingAreNotApprovalRequests() {
        assertThat(StartDateRules.isListRequest("新人導引進度")).isFalse();
        assertThat(StartDateRules.isListRequest("我的到職日是哪天，請核准")).isFalse();
        assertThat(StartDateRules.isListRequest("完成第 3 步")).isFalse();
        assertThat(StartDateRules.isListRequest(null)).isFalse();
    }

    @Test
    void confirmationAndRejectionMustBeExactPhrases() {
        assertThat(StartDateRules.isConfirmation("核准到職日")).isTrue();
        assertThat(StartDateRules.isConfirmation(" 核准到職日。")).isTrue();
        assertThat(StartDateRules.isConfirmation("核准")).isFalse();
        assertThat(StartDateRules.isConfirmation("我要核准到職日嗎")).isFalse();
        assertThat(StartDateRules.isRejection("駁回")).isTrue();
        assertThat(StartDateRules.isRejection("駁回到職日")).isTrue();
        assertThat(StartDateRules.isRejection("駁回到職日提案")).isTrue();
        assertThat(StartDateRules.isRejection("先不要駁回")).isFalse();
    }

    @Test
    void parsesAnAdjustedDateWithOrWithoutYear() {
        LocalDate today = LocalDate.parse("2026-11-30");

        assertThat(StartDateRules.parseAdjustment("到職日改成 2026-12-01", today)).contains(LocalDate.parse("2026-12-01"));
        assertThat(StartDateRules.parseAdjustment("到職日改為 12/7", today)).contains(LocalDate.parse("2026-12-07"));
        assertThat(StartDateRules.parseAdjustment("到職日調整為2027年1月4日", today)).contains(LocalDate.parse("2027-01-04"));
        assertThat(StartDateRules.parseAdjustment("到職日改成 2026-02-30", today)).isEmpty();
        assertThat(StartDateRules.parseAdjustment("到職日改成下週", today)).isEmpty();
        assertThat(StartDateRules.isAdjustment("到職日改成 12/1")).isTrue();
        assertThat(StartDateRules.isAdjustment("核准到職日")).isFalse();
    }
}
