package com.example.demo.actions;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditCleanupSchedulerTests {

    @Test
    void theScheduledRunOnlyProposesARequest() {
        AuditCleanupService service = mock(AuditCleanupService.class);
        when(service.proposeIfNeeded()).thenReturn(Optional.empty());

        new AuditCleanupScheduler(service).runScheduledCheck();

        verify(service).proposeIfNeeded();
    }

    @Test
    void aFailureIsLoggedAndDoesNotPropagate() {
        AuditCleanupService service = mock(AuditCleanupService.class);
        when(service.proposeIfNeeded()).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> new AuditCleanupScheduler(service).runScheduledCheck()).doesNotThrowAnyException();
    }
}
