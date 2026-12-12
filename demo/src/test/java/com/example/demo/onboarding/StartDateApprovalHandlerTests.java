package com.example.demo.onboarding;

import com.example.demo.ChatStatus;
import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class StartDateApprovalHandlerTests {

    private static final String MANAGER = "mgr_test@example.com";
    private static final String NEW_HIRE = "new@example.com";
    private static final String CONVERSATION = "m:c1";
    private static final String LIST = "待核准的到職日";

    private EmbeddedDatabase database;
    private OnboardingRepository onboarding;
    private StartDateProposalRepository proposals;
    private ActionLogRepository log;
    private StartDateApprovalHandler handler;
    private Instant now;

    private final Clock movingClock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-11-30T02:00:00Z");
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        onboarding = new OnboardingRepository(database);
        proposals = new StartDateProposalRepository(database);
        log = new ActionLogRepository(database);
        handler = new StartDateApprovalHandler(proposals, onboarding, log, mock(AuthorResolver.class), movingClock);
        // 新人在週六 (11/28) 第一次使用導引 → 暫用 11/28，agent 提議下個工作日 11/30
        onboarding.createProfileIfAbsent(NEW_HIRE, LocalDate.parse("2026-11-28"), null);
        proposals.proposeIfAbsent(NEW_HIRE, LocalDate.parse("2026-11-30"), LocalDateTime.parse("2026-11-28T10:00:00"));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private LocalDate startDateOfNewHire() {
        return onboarding.findProfile(NEW_HIRE).orElseThrow().startDate();
    }

    private String proposalStatus() {
        return proposals.findByEmail(NEW_HIRE).orElseThrow().status();
    }

    @Test
    void employeesCannotApproveAnything() {
        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, LIST, "dev_test@example.com", "DEVELOPER");

        assertThat(reply.status()).isEqualTo(ChatStatus.RBAC_DENIED);
        assertThat(reply.card()).isNull();
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.PENDING);
        assertThat(handler.hasPending(CONVERSATION, MANAGER)).isFalse();
    }

    @Test
    void saysSoWhenNothingIsWaiting() {
        proposals.decide(proposals.findByEmail(NEW_HIRE).orElseThrow().id(),
                StartDateProposalRepository.REJECTED, MANAGER, null, LocalDateTime.parse("2026-11-29T09:00:00"));

        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        assertThat(reply.answer()).contains("目前沒有待核准");
        assertThat(reply.card()).isNull();
    }

    @Test
    void showsACardAndChangesNothingUntilConfirmed() {
        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.card().type()).isEqualTo("ONBOARDING_START_DATE");
        assertThat(reply.card().fields()).extracting(com.example.demo.actions.ActionCard.Field::label)
                .containsExactly("新人", "到職日", "目前暫用", "提議依據");
        assertThat(reply.card().confirmMessage()).isEqualTo("核准到職日");
        assertThat(reply.card().cancelMessage()).isEqualTo("駁回");
        assertThat(reply.answer()).contains(NEW_HIRE, "2026-11-30", "目前暫用：2026-11-28", "核准到職日");
        assertThat(handler.hasPending(CONVERSATION, MANAGER)).isTrue();
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.PENDING);
        assertThat(log.list(MANAGER, 10)).extracting(ActionLogRepository.Entry::status)
                .containsExactly(ActionLogRepository.PROPOSED);
    }

    @Test
    void confirmingApprovesAndMovesTheStartDate() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, "核准到職日", MANAGER, "MANAGER");

        assertThat(reply.answer()).contains("已核准", NEW_HIRE, "2026-11-30");
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-30"));
        StartDateProposalRepository.Proposal stored = proposals.findByEmail(NEW_HIRE).orElseThrow();
        assertThat(stored.status()).isEqualTo(StartDateProposalRepository.APPROVED);
        assertThat(stored.decidedBy()).isEqualTo(MANAGER);
        assertThat(stored.finalDate()).isEqualTo(LocalDate.parse("2026-11-30"));
        assertThat(log.list(MANAGER, 10)).extracting(ActionLogRepository.Entry::status)
                .containsExactly(ActionLogRepository.EXECUTED);
        assertThat(handler.hasPending(CONVERSATION, MANAGER)).isFalse();
    }

    @Test
    void rejectingLeavesTheTemporaryStartDateInPlace() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, "駁回", MANAGER, "MANAGER");

        assertThat(reply.answer()).contains("已駁回");
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.REJECTED);
        assertThat(log.list(MANAGER, 10).get(0).resultRef()).isEqualTo("已駁回");
    }

    @Test
    void theManagerCanAdjustTheDateBeforeApproving() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        StartDateApprovalHandler.Reply adjusted =
                handler.handle(CONVERSATION, "到職日改成 2026-12-07", MANAGER, "MANAGER");
        handler.handle(CONVERSATION, "核准到職日", MANAGER, "MANAGER");

        assertThat(adjusted.card().fields().get(1).value()).startsWith("2026-12-07");
        assertThat(adjusted.card().fields().get(3).value()).contains("主管調整", "2026-11-30");
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-12-07"));
        assertThat(proposals.findByEmail(NEW_HIRE).orElseThrow().finalDate()).isEqualTo(LocalDate.parse("2026-12-07"));
        assertThat(log.list(MANAGER, 10)).extracting(ActionLogRepository.Entry::status)
                .containsExactlyInAnyOrder(ActionLogRepository.EXECUTED, ActionLogRepository.CANCELLED);
    }

    @Test
    void anAdjustedDateOutsideTheAllowedRangeIsRefusedAndTheCardStaysAsItWas() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        StartDateApprovalHandler.Reply tooLate =
                handler.handle(CONVERSATION, "到職日改成 2027-06-01", MANAGER, "MANAGER");
        StartDateApprovalHandler.Reply notADate =
                handler.handle(CONVERSATION, "到職日改成 2026-02-30", MANAGER, "MANAGER");
        handler.handle(CONVERSATION, "核准到職日", MANAGER, "MANAGER");

        assertThat(tooLate.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(notADate.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-30"));
    }

    @Test
    void cancellingClosesTheCardButKeepsTheProposalPending() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, "取消", MANAGER, "MANAGER");

        assertThat(reply.answer()).contains("仍在待核准清單");
        assertThat(handler.hasPending(CONVERSATION, MANAGER)).isFalse();
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.PENDING);
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(log.list(MANAGER, 10).get(0).status()).isEqualTo(ActionLogRepository.CANCELLED);
    }

    @Test
    void anExpiredCardCannotBeConfirmed() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");
        now = now.plusSeconds(11 * 60);

        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, "核准到職日", MANAGER, "MANAGER");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(reply.answer()).contains("目前沒有待核准");
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.PENDING);
        assertThat(log.list(MANAGER, 10).get(0).status()).isEqualTo(ActionLogRepository.EXPIRED);
    }

    @Test
    void confirmingWithoutACardDoesNothing() {
        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, "核准到職日", MANAGER, "MANAGER");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.PENDING);
    }

    @Test
    void mentionsHowManyOtherProposalsAreWaiting() {
        proposals.proposeIfAbsent("second@example.com", LocalDate.parse("2026-12-01"),
                LocalDateTime.parse("2026-11-29T10:00:00"));

        StartDateApprovalHandler.Reply reply = handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        assertThat(reply.answer()).contains(NEW_HIRE, "另有 1 筆待核准");
    }

    @Test
    void anotherManagerCannotApproveOrCancelTheCardEvenWithTheSameConversationId() {
        handler.handle(CONVERSATION, LIST, MANAGER, "MANAGER");

        StartDateApprovalHandler.Reply approve =
                handler.handle(CONVERSATION, "核准到職日", "other_mgr@example.com", "MANAGER");
        handler.handle(CONVERSATION, "駁回", "other_mgr@example.com", "MANAGER");

        assertThat(approve.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(startDateOfNewHire()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(proposalStatus()).isEqualTo(StartDateProposalRepository.PENDING);
        assertThat(handler.hasPending(CONVERSATION, MANAGER)).isTrue();
        assertThat(handler.hasPending(CONVERSATION, "other_mgr@example.com")).isFalse();
    }
}
