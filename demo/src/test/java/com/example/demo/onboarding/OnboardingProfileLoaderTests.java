package com.example.demo.onboarding;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class OnboardingProfileLoaderTests {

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

    private static ByteArrayInputStream json(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void importsNewProfilesButNeverOverwritesAnExistingOne() throws Exception {
        repository.createProfileIfAbsent("old@example.com", LocalDate.parse("2026-10-01"), "舊 Mentor");
        String entries = """
                [{"email":"old@example.com","start_date":"2026-11-28","mentor":"新 Mentor"},
                 {"email":"new@example.com","start_date":"2026-11-28","mentor":"陳大明"},
                 {"email":"","start_date":"2026-11-28"},
                 {"email":"nodate@example.com"}]
                """;

        int created = new OnboardingProfileLoader(repository).load(json(entries));

        assertThat(created).isEqualTo(1);
        assertThat(repository.findProfile("old@example.com")).get().satisfies(profile -> {
            assertThat(profile.startDate()).isEqualTo(LocalDate.parse("2026-10-01"));
            assertThat(profile.mentor()).isEqualTo("舊 Mentor");
        });
        assertThat(repository.findProfile("new@example.com")).get()
                .satisfies(profile -> assertThat(profile.mentor()).isEqualTo("陳大明"));
        assertThat(repository.findProfile("nodate@example.com")).isEmpty();
    }

    @Test
    void bundledProfilesFileIsValid() throws Exception {
        try (java.io.InputStream in = getClass().getResourceAsStream("/Data/onboarding_profiles.json")) {
            assertThat(in).isNotNull();
            assertThat(new OnboardingProfileLoader(repository).load(in)).isPositive();
        }
        assertThat(repository.findProfile("dev5_test@example.com")).get().satisfies(profile -> {
            assertThat(profile.startDate()).isEqualTo(LocalDate.parse("2026-12-01"));
            assertThat(profile.mentor()).isEqualTo("林小華、張威廉");
            assertThat(profile.firebaseUid()).isEqualTo("7OHgzQZz3bRqND8hGXuSvSL1Kap1");
            assertThat(profile.author()).isEqualTo("黃雅婷");
        });
    }
}
