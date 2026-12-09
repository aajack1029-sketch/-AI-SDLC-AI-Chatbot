package com.example.demo;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmIntentClassifierTests {

    @Test
    void parsesMultipleSupportedIntentLabels() {
        assertThat(LlmIntentClassifier.parseCategories("[\"DAILY_STATUS\",\"ENVIRONMENT_DOC\"]"))
                .containsExactly(IntentCategory.DAILY_STATUS, IntentCategory.ENVIRONMENT_DOC);
        assertThat(LlmIntentClassifier.parseCategories("GITHUB_SDLC"))
                .containsExactly(IntentCategory.GITHUB_SDLC);
    }

    @Test
    void parsesHandoverSummaryIntent() {
        assertThat(LlmIntentClassifier.parseCategories("handover_summary"))
                .containsExactly(IntentCategory.HANDOVER_SUMMARY);
    }

    @Test
    void parsesOnboardingGuideIntent() {
        assertThat(LlmIntentClassifier.parseCategories("onboarding_guide"))
                .containsExactly(IntentCategory.ONBOARDING_GUIDE);
        assertThat(LlmIntentClassifier.parseCategories("onboarding_flow"))
                .containsExactly(IntentCategory.ONBOARDING_FLOW);
    }

    @Test
    void rejectsEmptyOrUnsupportedClassifierOutput() {
        assertThatThrownBy(() -> LlmIntentClassifier.parseCategories(" "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("empty categories");
        assertThatThrownBy(() -> LlmIntentClassifier.parseCategories("OTHER"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported or incompatible categories");
    }

    @Test
    void removesDuplicateLabelsAndRejectsMixedGeneralChat() {
        assertThat(LlmIntentClassifier.parseCategories("DAILY_STATUS, DAILY_STATUS"))
                .isEqualTo(List.of(IntentCategory.DAILY_STATUS));
        assertThatThrownBy(() -> LlmIntentClassifier.parseCategories("GENERAL_CHAT, DAILY_STATUS"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported or incompatible categories");
    }

    @Test
    void rejectsExplanationsAndExclusiveIntentCombinations() {
        assertThatThrownBy(() -> LlmIntentClassifier.parseCategories("答案是 DAILY_STATUS"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported or incompatible categories");
        assertThatThrownBy(() -> LlmIntentClassifier.parseCategories(
                "[\"HANDOVER_SUMMARY\",\"DAILY_STATUS\"]"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported or incompatible categories");
        assertThatThrownBy(() -> LlmIntentClassifier.parseCategories(
                "[\"DAILY_STATUS\"] extra"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("unsupported or incompatible categories");
    }
}
