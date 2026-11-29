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
}
