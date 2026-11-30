package com.example.demo.analytics;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AnalyticsIntentRulesTests {

    @Test
    void recognisesStagnationQuestions() {
        assertThat(AnalyticsIntentRules.isStagnationRequest("哪些任務停滯了？")).isTrue();
        assertThat(AnalyticsIntentRules.isStagnationRequest("有沒有任務卡很久")).isTrue();
        assertThat(AnalyticsIntentRules.isStagnationRequest("最近有哪些任務沒進展")).isTrue();
        assertThat(AnalyticsIntentRules.isStagnationRequest("幫我做瓶頸任務分析")).isTrue();
    }

    @Test
    void ignoresOtherQuestions() {
        assertThat(AnalyticsIntentRules.isStagnationRequest("最近有哪些工作日報提到測試？")).isFalse();
        assertThat(AnalyticsIntentRules.isStagnationRequest("幫我整理我的交接")).isFalse();
        assertThat(AnalyticsIntentRules.isStagnationRequest("目前測試機的 IP 是多少？")).isFalse();
        assertThat(AnalyticsIntentRules.isStagnationRequest("開 IT 工單：筆電無法連上公司 VPN")).isFalse();
        assertThat(AnalyticsIntentRules.isStagnationRequest(null)).isFalse();
    }

    @Test
    void recognisesWeeklyTrendAndPerformanceQuestions() {
        assertThat(AnalyticsIntentRules.isTrendRequest("給我每週進度趨勢")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("本週績效指標如何")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("畫出進度折線圖")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("陳大明的每週表現")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("這週的趨勢")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("最近的走勢")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("看加權回報量")).isTrue();
        assertThat(AnalyticsIntentRules.isTrendRequest("請說明一下目前半導體產業的整體市場趨勢與未來發展方向")).isFalse();
        assertThat(AnalyticsIntentRules.isTrendRequest("哪些任務停滯了？")).isFalse();
        assertThat(AnalyticsIntentRules.isTrendRequest("最近有哪些工作日報提到測試？")).isFalse();
        assertThat(AnalyticsIntentRules.isTrendRequest("新人導引進度")).isFalse();
        assertThat(AnalyticsIntentRules.isTrendRequest("幫我整理我的交接")).isFalse();
        assertThat(AnalyticsIntentRules.isTrendRequest(null)).isFalse();
    }
}
