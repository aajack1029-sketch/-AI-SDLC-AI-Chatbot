package com.example.demo.onboarding;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OnboardingStepCatalogTests {

    @Test
    void bundledStepsAreOrderedWithinThirtyDaysAndReferenceExistingSopDocuments() throws Exception {
        List<OnboardingStep> steps = new OnboardingStepCatalog().steps();
        Set<String> sopIds;
        try (InputStream in = getClass().getResourceAsStream("/Data/onboarding_sop.json")) {
            sopIds = new ObjectMapper().readValue(in, new TypeReference<List<Map<String, Object>>>() {})
                    .stream().map(entry -> entry.get("document_id").toString()).collect(Collectors.toSet());
        }

        assertThat(steps).hasSize(10);
        assertThat(steps).extracting(OnboardingStep::step).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
        assertThat(steps).extracting(OnboardingStep::dayFrom)
                .isSorted()
                .allSatisfy(day -> assertThat(day).isBetween(1, OnboardingFlowService.PROGRAM_DAYS));
        assertThat(steps).allSatisfy(step -> assertThat(sopIds).contains(step.docRef()));
    }

    @Test
    void rejectsDuplicateStepNumbersAndEmptyLists() {
        String duplicate = """
                [{"step":1,"day_from":1,"title":"甲"},{"step":1,"day_from":2,"title":"乙"}]
                """;
        assertThatThrownBy(() -> OnboardingStepCatalog.parse(stream(duplicate)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("重複");
        assertThatThrownBy(() -> OnboardingStepCatalog.parse(stream("[]")))
                .isInstanceOf(IllegalStateException.class);
    }

    private static InputStream stream(String json) {
        return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    }
}
