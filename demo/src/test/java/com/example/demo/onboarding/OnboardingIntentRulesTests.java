package com.example.demo.onboarding;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OnboardingIntentRulesTests {

    @Test
    void recognizesOnboardingAndPolicyQuestions() {
        assertThat(OnboardingIntentRules.isOnboardingRequest("日報要怎麼寫？請給我範例")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("我該怎麼寫日報")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("我是新人，第一週該做什麼？")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("特休有幾天？")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("請假規定是什麼")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("請假代理流程要怎麼設定？")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("如何設定請假代理")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("公司福利有哪些")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("本機環境建置步驟")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("怎麼安裝 JDK")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("Pull Request 流程是什麼")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("30 天學習路線")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("模組負責人是誰")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("誰負責後端模組？")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("找誰問前端問題？")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("我的 Mentor 是誰？")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("導師的聯絡方式")).isTrue();
        assertThat(OnboardingIntentRules.isOnboardingRequest("模組窗口是誰？")).isTrue();
    }

    @Test
    void leavesLookupQuestionsAndExistingFlowsToTheOtherAgents() {
        assertThat(OnboardingIntentRules.isOnboardingRequest("目前測試機的 IP 是多少？")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("最近有哪些工作日報提到測試？")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("陳大明最近做了什麼？")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("查詢請假交接")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("開立交接 Issue")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("請說明測試 Issue 的內容")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("測試機環境配置與部署 SOP 在哪？")).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest(null)).isFalse();
        assertThat(OnboardingIntentRules.isOnboardingRequest("  ")).isFalse();
    }
}
