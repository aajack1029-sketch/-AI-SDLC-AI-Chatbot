package com.example.demo.onboarding;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class OnboardingRepositoryTests {

    private EmbeddedDatabase database;
    private OnboardingRepository repository;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new OnboardingRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void createsAProfileOnceAndNeverOverwritesIt() {
        OnboardingRepository.Profile first = repository.createProfileIfAbsent(
                "New@Example.com", LocalDate.parse("2026-11-01"), "陳大明");
        OnboardingRepository.Profile second = repository.createProfileIfAbsent(
                "new@example.com", LocalDate.parse("2026-12-01"), "林小華");

        assertThat(first.email()).isEqualTo("new@example.com");
        assertThat(second).isEqualTo(first);
        assertThat(repository.findProfile("NEW@example.com")).contains(first);
        assertThat(repository.findProfile("other@example.com")).isEmpty();
    }

    @Test
    void allowsAProfileWithoutAMentor() {
        repository.createProfileIfAbsent("a@example.com", LocalDate.parse("2026-11-01"), null);

        assertThat(repository.findProfile("a@example.com")).get()
                .satisfies(profile -> assertThat(profile.mentor()).isNull());
    }

    @Test
    void marksAStepCompletedOnlyOncePerUser() {
        LocalDateTime now = LocalDateTime.parse("2026-11-02T10:00:00");

        assertThat(repository.markCompleted("a@example.com", 3, now)).isTrue();
        assertThat(repository.markCompleted("A@example.com", 3, now.plusHours(1))).isFalse();
        assertThat(repository.markCompleted("b@example.com", 3, now)).isTrue();
        repository.markCompleted("a@example.com", 5, now);

        assertThat(repository.completedSteps("a@example.com")).containsExactlyInAnyOrder(3, 5);
        assertThat(repository.completedSteps("b@example.com")).containsExactly(3);
        assertThat(repository.completedSteps("nobody@example.com")).isEmpty();
    }
}
