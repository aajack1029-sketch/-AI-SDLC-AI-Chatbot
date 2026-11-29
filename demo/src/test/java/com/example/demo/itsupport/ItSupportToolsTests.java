package com.example.demo.itsupport;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ItSupportToolsTests {

    private final ItTicketRepository repository = mock(ItTicketRepository.class);
    private final ItSupportTools tools = new ItSupportTools(
            repository, Clock.fixed(Instant.parse("2026-11-29T02:00:00Z"), ZoneId.of("Asia/Taipei")));

    @Test
    void neverCreatesATicketWithoutExplicitConfirmation() {
        assertThat(tools.createItSupportTicket(false, "a@example.com", "設備", "螢幕壞了")).isNull();

        verifyNoInteractions(repository);
    }

    @Test
    void rejectsIncompleteOrOversizedRequestsEvenWhenConfirmed() {
        assertThat(tools.createItSupportTicket(true, "", "設備", "螢幕壞了")).isNull();
        assertThat(tools.createItSupportTicket(true, "a@example.com", "設備", "  ")).isNull();
        assertThat(tools.createItSupportTicket(true, "a@example.com", "設備", "字".repeat(501))).isNull();

        verifyNoInteractions(repository);
    }

    @Test
    void createsTheTicketOnceConfirmedAndDefaultsTheCategory() {
        ItTicketRepository.Ticket created = new ItTicketRepository.Ticket(
                7, "a@example.com", "其他", "螢幕壞了", "OPEN", java.time.LocalDateTime.now());
        when(repository.create(anyString(), anyString(), anyString(), any())).thenReturn(created);

        assertThat(tools.createItSupportTicket(true, "a@example.com", " ", " 螢幕壞了 ")).isEqualTo(created);

        verify(repository).create(
                "a@example.com", "其他", "螢幕壞了", java.time.LocalDateTime.parse("2026-11-29T10:00:00"));
    }
}
