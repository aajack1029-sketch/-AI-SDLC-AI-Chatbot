package com.example.demo.onboarding;

import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/**
 * 新人導引的狀態機：依到職天數 (Day 1～30) 與已完成的步驟，算出每一步是
 * 已完成 (DONE)、現在該做 (DUE) 或之後才輪到 (UPCOMING)。所有狀態都存在 SQL，對話中斷也不會遺失。
 */
@Service
public class OnboardingFlowService {

    public static final int PROGRAM_DAYS = 30;

    public enum StepState { DONE, DUE, UPCOMING }

    public record StepView(OnboardingStep step, StepState state) {}

    public record Status(
            LocalDate startDate,
            int dayNumber,
            String mentor,
            int totalSteps,
            int completedSteps,
            List<StepView> steps) {

        public boolean allDone() {
            return completedSteps >= totalSteps;
        }
    }

    private final OnboardingRepository repository;
    private final OnboardingStepCatalog catalog;

    public OnboardingFlowService(OnboardingRepository repository, OnboardingStepCatalog catalog) {
        this.repository = repository;
        this.catalog = catalog;
    }

    /** 第一次查詢的新人以「今天」為 Day 1。 */
    public Status status(String email, LocalDate today) {
        OnboardingRepository.Profile profile = repository.createProfileIfAbsent(email, today, null);
        return build(profile, repository.completedSteps(email), today, catalog.steps());
    }

    /** 標記步驟完成 (重複標記不會出錯)。步驟編號不存在時丟出 IllegalArgumentException。 */
    public Status complete(String email, int stepNumber, LocalDate today, LocalDateTime now) {
        boolean exists = catalog.steps().stream().anyMatch(step -> step.step() == stepNumber);
        if (!exists) {
            throw new IllegalArgumentException(
                    "沒有第 %d 步，導引共有 %d 步。".formatted(stepNumber, catalog.steps().size()));
        }
        repository.createProfileIfAbsent(email, today, null);
        repository.markCompleted(email, stepNumber, now);
        return status(email, today);
    }

    static Status build(
            OnboardingRepository.Profile profile, Set<Integer> completed,
            LocalDate today, List<OnboardingStep> steps) {
        int day = (int) Math.max(1, ChronoUnit.DAYS.between(profile.startDate(), today) + 1);
        List<StepView> views = steps.stream().map(step -> new StepView(step,
                completed.contains(step.step()) ? StepState.DONE
                        : step.dayFrom() <= day ? StepState.DUE : StepState.UPCOMING)).toList();
        int done = (int) views.stream().filter(view -> view.state() == StepState.DONE).count();
        return new Status(profile.startDate(), day, profile.mentor(), steps.size(), done, views);
    }
}
