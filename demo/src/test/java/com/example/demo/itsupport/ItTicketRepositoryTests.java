package com.example.demo.itsupport;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ItTicketRepositoryTests {

    private EmbeddedDatabase database;
    private ItTicketRepository repository;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new ItTicketRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void createsOpenTicketsWithIncreasingCodesAndListsOnlyTheRequestersOwn() {
        LocalDateTime now = LocalDateTime.parse("2026-11-29T10:00:00");

        ItTicketRepository.Ticket first = repository.create("A@Example.com", "設備", "螢幕壞了", now);
        ItTicketRepository.Ticket second = repository.create("a@example.com", "軟體", "需要授權", now.plusMinutes(1));
        repository.create("b@example.com", "其他", "別人的問題", now);

        assertThat(first.status()).isEqualTo("OPEN");
        assertThat(first.requesterEmail()).isEqualTo("a@example.com");
        assertThat(first.code()).matches("IT-\\d{4}");
        assertThat(second.id()).isGreaterThan(first.id());
        assertThat(repository.findByRequester("A@example.com"))
                .extracting(ItTicketRepository.Ticket::summary).containsExactly("需要授權", "螢幕壞了");
        assertThat(repository.findByRequester("nobody@example.com")).isEmpty();
    }
}
