package com.example.demo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BroadCoverageRulesTests {

    @Test
    void questionsAboutEveryoneAreBroad() {
        assertThat(BroadCoverageRules.isBroadQuery("請整理出 10/05 當天所有同仁的工作日報摘要。")).isTrue();
        assertThat(BroadCoverageRules.isBroadQuery("請整理本週團隊的工作日報摘要。")).isTrue();
        assertThat(BroadCoverageRules.isBroadQuery("每位同仁今天做了什麼")).isTrue();
        assertThat(BroadCoverageRules.isBroadQuery("列出全組今天的進度")).isTrue();
    }

    @Test
    void questionsAboutOnePersonAreNotBroad() {
        assertThat(BroadCoverageRules.isBroadQuery("同仁陳大明去客戶端建置遇到什麼問題？")).isFalse();
        assertThat(BroadCoverageRules.isBroadQuery("陳大明今天的進度")).isFalse();
        assertThat(BroadCoverageRules.isBroadQuery("林小華在 10/07 關閉了幾台測試機 VM？")).isFalse();
        assertThat(BroadCoverageRules.isBroadQuery(null)).isFalse();
    }
}
