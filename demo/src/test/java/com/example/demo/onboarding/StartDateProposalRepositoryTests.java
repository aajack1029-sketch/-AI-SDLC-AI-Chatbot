package com.example.demo.onboarding;

import com.example.demo.onboarding.StartDateProposalRepository.Proposal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class StartDateProposalRepositoryTests {

    private static final LocalDateTime T0 = LocalDateTime.parse("2026-11-28T10:00:00");

    private EmbeddedDatabase database;
    private StartDateProposalRepository repository;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new StartDateProposalRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void oneProposalPerAccountEvenAfterItWasDecided() {
        assertThat(repository.proposeIfAbsent("New@Example.com", LocalDate.parse("2026-11-30"), T0)).isTrue();
        assertThat(repository.proposeIfAbsent("new@example.com", LocalDate.parse("2026-12-01"), T0)).isFalse();
        long id = repository.findByEmail("NEW@example.com").orElseThrow().id();
        repository.decide(id, StartDateProposalRepository.REJECTED, "mgr@example.com", null, T0.plusHours(1));

        assertThat(repository.proposeIfAbsent("new@example.com", LocalDate.parse("2026-12-02"), T0)).isFalse();
        assertThat(repository.countPending()).isZero();
    }

    @Test
    void oldestPendingComesFirstAndDecidedOnesAreSkipped() {
        repository.proposeIfAbsent("b@example.com", LocalDate.parse("2026-11-30"), T0.plusMinutes(5));
        repository.proposeIfAbsent("a@example.com", LocalDate.parse("2026-11-30"), T0);
        assertThat(repository.oldestPending()).map(Proposal::email).contains("a@example.com");
        assertThat(repository.countPending()).isEqualTo(2);

        Proposal first = repository.oldestPending().orElseThrow();
        repository.decide(first.id(), StartDateProposalRepository.APPROVED, "mgr@example.com",
                LocalDate.parse("2026-12-01"), T0.plusHours(1));

        assertThat(repository.oldestPending()).map(Proposal::email).contains("b@example.com");
        assertThat(repository.countPending()).isEqualTo(1);
    }

    @Test
    void aDecisionIsStoredOnceAndCannotBeOverwritten() {
        repository.proposeIfAbsent("a@example.com", LocalDate.parse("2026-11-30"), T0);
        long id = repository.findByEmail("a@example.com").orElseThrow().id();

        assertThat(repository.decide(id, StartDateProposalRepository.APPROVED, "Mgr@Example.com",
                LocalDate.parse("2026-12-01"), T0.plusHours(1))).isTrue();
        assertThat(repository.decide(id, StartDateProposalRepository.REJECTED, "other@example.com",
                null, T0.plusHours(2))).isFalse();

        Proposal stored = repository.findById(id).orElseThrow();
        assertThat(stored.status()).isEqualTo(StartDateProposalRepository.APPROVED);
        assertThat(stored.decidedBy()).isEqualTo("mgr@example.com");
        assertThat(stored.finalDate()).isEqualTo(LocalDate.parse("2026-12-01"));
        assertThat(stored.proposedDate()).isEqualTo(LocalDate.parse("2026-11-30"));
    }
}
