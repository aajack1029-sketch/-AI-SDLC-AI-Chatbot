package com.example.demo.onboarding;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OnboardingFlowRulesTests {

    private static OnboardingFlowRules.Command parse(String query) {
        return OnboardingFlowRules.parse(query).orElseThrow();
    }

    @Test
    void parsesCompleteStepCommandsWithTheStepNumber() {
        assertThat(parse("完成第 3 步")).isEqualTo(
                new OnboardingFlowRules.Command(OnboardingFlowRules.Kind.COMPLETE_STEP, 3));
        assertThat(parse("我完成了第10步")).isEqualTo(
                new OnboardingFlowRules.Command(OnboardingFlowRules.Kind.COMPLETE_STEP, 10));
        assertThat(parse("第 4 步做完了")).isEqualTo(
                new OnboardingFlowRules.Command(OnboardingFlowRules.Kind.COMPLETE_STEP, 4));
        assertThat(parse("步驟 2 完成")).isEqualTo(
                new OnboardingFlowRules.Command(OnboardingFlowRules.Kind.COMPLETE_STEP, 2));
    }

    @Test
    void parsesStatusMentorAndRecommendationCommands() {
        assertThat(parse("新人導引進度").kind()).isEqualTo(OnboardingFlowRules.Kind.STATUS);
        assertThat(parse("我的導引做到哪了").kind()).isEqualTo(OnboardingFlowRules.Kind.STATUS);
        assertThat(parse("開始新人導引").kind()).isEqualTo(OnboardingFlowRules.Kind.STATUS);
        assertThat(parse("我的 Mentor 是誰").kind()).isEqualTo(OnboardingFlowRules.Kind.MENTOR_ASSIGNED);
        assertThat(parse("Mentor 的聯絡方式").kind()).isEqualTo(OnboardingFlowRules.Kind.MENTOR_ASSIGNED);
        assertThat(parse("前端打包的問題該問誰？").kind()).isEqualTo(OnboardingFlowRules.Kind.MENTOR_RECOMMEND);
        assertThat(parse("Docker 部署的問題要找誰").kind()).isEqualTo(OnboardingFlowRules.Kind.MENTOR_RECOMMEND);
    }

    @Test
    void ignoresEverythingElse() {
        assertThat(OnboardingFlowRules.parse("日報要怎麼寫？請給我範例")).isEmpty();
        assertThat(OnboardingFlowRules.parse("特休有幾天？")).isEmpty();
        assertThat(OnboardingFlowRules.parse("我今天完成了 3 項任務")).isEmpty();
        assertThat(OnboardingFlowRules.parse("目前測試機的 IP 是多少？")).isEmpty();
        assertThat(OnboardingFlowRules.parse("陳大明最近做了什麼？")).isEmpty();
        assertThat(OnboardingFlowRules.parse("幫我整理我的交接")).isEmpty();
        assertThat(OnboardingFlowRules.parse(null)).isEmpty();
    }
}
