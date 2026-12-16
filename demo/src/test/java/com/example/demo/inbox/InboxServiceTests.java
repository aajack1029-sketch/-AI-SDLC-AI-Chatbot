package com.example.demo.inbox;

import com.example.demo.alerts.AlertRepository;
import com.example.demo.alerts.AlertService;
import com.example.demo.onboarding.OnboardingFlowService;
import com.example.demo.onboarding.OnboardingStep;
import com.example.demo.onboarding.StartDateProposalRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InboxServiceTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    private final AlertService alertService = mock(AlertService.class);
    private final StartDateProposalRepository proposals = mock(StartDateProposalRepository.class);
    private final OnboardingFlowService onboarding = mock(OnboardingFlowService.class);
    private final InboxService service = new InboxService(alertService, proposals, onboarding);

    private static AlertRepository.Alert alert(long id, String author, String status) {
        return new AlertRepository.Alert(id, author, "任務" + id, "", 9, TODAY, status,
                LocalDateTime.of(2026, 12, 16, 9, 30), LocalDateTime.of(2026, 12, 16, 9, 30));
    }

    private static StartDateProposalRepository.Proposal proposal(long id, String email) {
        return new StartDateProposalRepository.Proposal(id, email, LocalDate.of(2026, 12, 21),
                StartDateProposalRepository.PENDING, LocalDateTime.of(2026, 12, 14, 9, 0), null, null, null);
    }

    private static OnboardingFlowService.StepView step(int number, int dayFrom, OnboardingFlowService.StepState state) {
        return new OnboardingFlowService.StepView(
                new OnboardingStep(number, dayFrom, "步驟" + number, "說明" + number, "DOC-" + number), state);
    }

    @Test
    void managerSeesPendingStartDatesAndOnlyUnconfirmedAlerts() {
        when(proposals.countPending()).thenReturn(1);
        when(proposals.listPending(InboxService.MAX_PER_TYPE)).thenReturn(List.of(proposal(1, "new@example.com")));
        when(alertService.list("MANAGER", null, null, false)).thenReturn(List.of(
                alert(1, "林小華", AlertRepository.OPEN), alert(2, "陳大明", AlertRepository.ACKNOWLEDGED)));

        InboxService.Inbox inbox = service.forManager();

        assertThat(inbox.role()).isEqualTo("MANAGER");
        assertThat(inbox.total()).isEqualTo(2);
        assertThat(inbox.items()).extracting(InboxService.Item::type)
                .containsExactly(InboxService.START_DATE, InboxService.ALERT);
        assertThat(inbox.items().get(0).title()).contains("new@example.com");
        assertThat(inbox.items().get(0).detail()).contains("2026-12-21");
        assertThat(inbox.items().get(1).title()).contains("林小華").contains("任務1");
    }

    @Test
    void managerInboxIsEmptyWhenNothingNeedsAttention() {
        when(alertService.list("MANAGER", null, null, false)).thenReturn(List.of());
        when(proposals.listPending(InboxService.MAX_PER_TYPE)).thenReturn(List.of());

        InboxService.Inbox inbox = service.forManager();

        assertThat(inbox.total()).isZero();
        assertThat(inbox.items()).isEmpty();
    }

    @Test
    void capsEachTypeButReportsTheRealTotal() {
        when(proposals.countPending()).thenReturn(25);
        when(proposals.listPending(InboxService.MAX_PER_TYPE)).thenReturn(IntStream.rangeClosed(1, 10)
                .mapToObj(i -> proposal(i, "n" + i + "@example.com")).toList());
        when(alertService.list("MANAGER", null, null, false)).thenReturn(IntStream.rangeClosed(1, 12)
                .mapToObj(i -> alert(i, "同仁" + i, AlertRepository.OPEN)).toList());

        InboxService.Inbox inbox = service.forManager();

        assertThat(inbox.total()).isEqualTo(25 + 12);
        assertThat(inbox.items()).hasSize(20);
    }

    @Test
    void developerSeesDueStepsAndOwnOpenAlertsButNotUpcomingOrDoneSteps() {
        when(onboarding.peek("dev@example.com", TODAY)).thenReturn(Optional.of(new OnboardingFlowService.Status(
                TODAY.minusDays(2), 3, "Mentor", 3, 1, List.of(
                        step(1, 1, OnboardingFlowService.StepState.DONE),
                        step(2, 1, OnboardingFlowService.StepState.DUE),
                        step(3, 10, OnboardingFlowService.StepState.UPCOMING)))));
        when(alertService.list("DEVELOPER", "林小華", null, false))
                .thenReturn(List.of(alert(5, "林小華", AlertRepository.OPEN)));

        InboxService.Inbox inbox = service.forDeveloper("林小華", "dev@example.com", TODAY);

        assertThat(inbox.role()).isEqualTo("DEVELOPER");
        assertThat(inbox.total()).isEqualTo(2);
        assertThat(inbox.items()).extracting(InboxService.Item::type)
                .containsExactly(InboxService.ONBOARDING, InboxService.ALERT);
        assertThat(inbox.items().get(0).title()).contains("第 2 步").contains("步驟2");
        assertThat(inbox.items().get(0).action()).contains("完成第 2 步");
        assertThat(inbox.items().get(1).title()).doesNotContain("林小華｜");
    }

    @Test
    void developerWithoutOnboardingDataOrAuthorMappingGetsAnEmptyInboxAndNothingIsCreated() {
        when(onboarding.peek("dev@example.com", TODAY)).thenReturn(Optional.empty());

        InboxService.Inbox inbox = service.forDeveloper(null, "dev@example.com", TODAY);

        assertThat(inbox.total()).isZero();
        assertThat(inbox.items()).isEmpty();
        verify(onboarding).peek("dev@example.com", TODAY);
        verifyNoInteractions(alertService, proposals);

        InboxService.Inbox noIdentity = service.forDeveloper(null, null, TODAY);
        assertThat(noIdentity.total()).isZero();
    }
}
