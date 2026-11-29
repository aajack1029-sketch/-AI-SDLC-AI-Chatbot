package com.example.demo.onboarding;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OnboardingFlowServiceTests {

    private static final List<OnboardingStep> STEPS = List.of(
            new OnboardingStep(1, 1, "第一步", "", "DOC-A"),
            new OnboardingStep(2, 3, "第二步", "", "DOC-B"),
            new OnboardingStep(3, 10, "第三步", "", "DOC-C"));

    private EmbeddedDatabase database;
    private OnboardingRepository repository;
    private OnboardingFlowService service;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new OnboardingRepository(database);
        service = new OnboardingFlowService(repository, new OnboardingStepCatalog(STEPS));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private static OnboardingFlowService.StepState stateOf(OnboardingFlowService.Status status, int step) {
        return status.steps().stream().filter(view -> view.step().step() == step)
                .findFirst().orElseThrow().state();
    }

    @Test
    void firstVisitStartsOnDayOneWithTodayAsTheStartDate() {
        LocalDate today = LocalDate.parse("2026-11-28");

        OnboardingFlowService.Status status = service.status("new@example.com", today);

        assertThat(status.startDate()).isEqualTo(today);
        assertThat(status.dayNumber()).isEqualTo(1);
        assertThat(status.completedSteps()).isZero();
        assertThat(stateOf(status, 1)).isEqualTo(OnboardingFlowService.StepState.DUE);
        assertThat(stateOf(status, 2)).isEqualTo(OnboardingFlowService.StepState.UPCOMING);
        assertThat(stateOf(status, 3)).isEqualTo(OnboardingFlowService.StepState.UPCOMING);
    }

    @Test
    void stepsBecomeDueAsTheDaysPass() {
        repository.createProfileIfAbsent("a@example.com", LocalDate.parse("2026-11-01"), "陳大明");

        OnboardingFlowService.Status day3 = service.status("a@example.com", LocalDate.parse("2026-11-03"));
        OnboardingFlowService.Status day11 = service.status("a@example.com", LocalDate.parse("2026-11-11"));

        assertThat(day3.dayNumber()).isEqualTo(3);
        assertThat(stateOf(day3, 2)).isEqualTo(OnboardingFlowService.StepState.DUE);
        assertThat(stateOf(day3, 3)).isEqualTo(OnboardingFlowService.StepState.UPCOMING);
        assertThat(day11.dayNumber()).isEqualTo(11);
        assertThat(stateOf(day11, 3)).isEqualTo(OnboardingFlowService.StepState.DUE);
        assertThat(day11.mentor()).isEqualTo("陳大明");
    }

    @Test
    void completingStepsIsRememberedAndIdempotent() {
        LocalDate today = LocalDate.parse("2026-11-28");
        LocalDateTime now = today.atTime(9, 0);

        service.complete("a@example.com", 1, today, now);
        OnboardingFlowService.Status again = service.complete("a@example.com", 1, today, now.plusMinutes(5));

        assertThat(again.completedSteps()).isEqualTo(1);
        assertThat(stateOf(again, 1)).isEqualTo(OnboardingFlowService.StepState.DONE);
        assertThat(service.status("a@example.com", today).completedSteps()).isEqualTo(1);
        assertThat(service.status("b@example.com", today).completedSteps()).isZero();
        assertThat(again.allDone()).isFalse();
    }

    @Test
    void allDoneWhenEveryStepIsCompleted() {
        LocalDate today = LocalDate.parse("2026-11-28");
        for (int step = 1; step <= 3; step++) {
            service.complete("a@example.com", step, today, today.atTime(9, step));
        }

        assertThat(service.status("a@example.com", today).allDone()).isTrue();
    }

    @Test
    void rejectsAStepThatDoesNotExist() {
        assertThatThrownBy(() -> service.complete(
                "a@example.com", 99, LocalDate.parse("2026-11-28"), LocalDateTime.parse("2026-11-28T09:00:00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("沒有第 99 步");
        assertThat(service.status("a@example.com", LocalDate.parse("2026-11-28")).completedSteps()).isZero();
    }

    @Test
    void buildNeverReportsADayBeforeDayOne() {
        OnboardingRepository.Profile profile = new OnboardingRepository.Profile(
                "a@example.com", LocalDate.parse("2026-11-10"), null);

        OnboardingFlowService.Status status = OnboardingFlowService.build(
                profile, Set.of(), LocalDate.parse("2026-11-01"), STEPS);

        assertThat(status.dayNumber()).isEqualTo(1);
    }
}
