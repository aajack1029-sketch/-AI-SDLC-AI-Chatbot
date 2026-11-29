package com.example.demo.alerts;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AlertSchedulerTests {

    @Test
    void runsTheCheckAndSwallowsFailuresSoTheScheduleKeepsRunning() {
        AlertService service = mock(AlertService.class);
        when(service.runCheck())
                .thenReturn(new AlertService.RunResult(java.time.LocalDate.parse("2026-11-27"), 1, 0, 1))
                .thenThrow(new IllegalStateException("db down"));
        AlertScheduler scheduler = new AlertScheduler(service);

        assertThatCode(scheduler::runScheduledCheck).doesNotThrowAnyException();
        assertThatCode(scheduler::runScheduledCheck).doesNotThrowAnyException();
        verify(service, org.mockito.Mockito.times(2)).runCheck();
    }
}
