package com.example.demo.onboarding;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 新人導引的步驟清單，來自 Data/onboarding_steps.json。 */
@Component
public class OnboardingStepCatalog {

    static final String RESOURCE = "/Data/onboarding_steps.json";

    private final List<OnboardingStep> steps;

    @Autowired
    public OnboardingStepCatalog() {
        try (InputStream in = getClass().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("未找到必要的 " + RESOURCE);
            }
            this.steps = parse(in);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    OnboardingStepCatalog(List<OnboardingStep> steps) {
        this.steps = List.copyOf(steps);
    }

    public List<OnboardingStep> steps() {
        return steps;
    }

    static List<OnboardingStep> parse(InputStream in) throws IOException {
        List<Map<String, Object>> entries =
                new ObjectMapper().readValue(in, new TypeReference<List<Map<String, Object>>>() {});
        Set<Integer> seen = new HashSet<>();
        List<OnboardingStep> parsed = entries.stream().map(entry -> {
            int step = ((Number) entry.get("step")).intValue();
            int dayFrom = ((Number) entry.get("day_from")).intValue();
            String title = String.valueOf(entry.get("title"));
            if (!seen.add(step)) {
                throw new IllegalStateException("導引步驟編號重複：" + step);
            }
            if (dayFrom < 1 || title.isBlank()) {
                throw new IllegalStateException("導引步驟 " + step + " 的 day_from 或 title 不正確");
            }
            Object description = entry.get("description");
            Object docRef = entry.get("doc_ref");
            return new OnboardingStep(step, dayFrom, title,
                    description == null ? "" : description.toString(),
                    docRef == null ? "" : docRef.toString());
        }).sorted(Comparator.comparingInt(OnboardingStep::step)).toList();
        if (parsed.isEmpty()) {
            throw new IllegalStateException("導引步驟不可為空");
        }
        return parsed;
    }
}
