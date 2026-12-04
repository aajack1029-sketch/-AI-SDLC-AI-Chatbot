package com.example.demo.tools;

import com.example.demo.ChatStatus;
import com.example.demo.actions.ActionCard;
import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HandoverIssueHandlerTests {

    private static final String CREATED = """
            {"status":"created","message":"ok","issueNumber":5,"issueUrl":"https://github.com/t/r/issues/5"}""";

    private SdLcActionTools tools;
    private ActionLogRepository log;
    private MutableClock clock;
    private HandoverIssueHandler handler;

    @BeforeEach
    void setUp() {
        tools = mock(SdLcActionTools.class);
        log = mock(ActionLogRepository.class);
        when(log.propose(anyString(), anyString(), anyString(), anyString(), any())).thenReturn(7L);
        clock = new MutableClock(Instant.parse("2026-12-05T02:00:00Z"));
        AuthorResolver resolver = mock(AuthorResolver.class);
        when(resolver.resolveEmail(any())).thenAnswer(invocation -> {
            Object auth = invocation.getArgument(0);
            return auth == null ? Optional.empty() : Optional.of(((TestingAuthenticationToken) auth).getName());
        });
        handler = new HandoverIssueHandler(tools, resolver, clock);
        handler.setActionLog(log);
        login("dev@example.com", "ROLE_DEVELOPER");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void login(String email, String... roles) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(email, "n/a", roles);
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void registersItselfAsTheOnlyWayTheModelCanTouchHandoverIssues() {
        verify(tools).setProposals(handler);
    }

    @Test
    void aProposalOnlyCreatesADraftAndNeverCallsGitHub() {
        String reply = handler.propose("陳大明", "octocat", "10/06 請假去 A 客戶端做環境建置的交接");

        assertThat(reply).contains("draft_created", "不可以宣稱已經建立");
        verify(tools, never()).createHandoverTicket(anyBoolean(), anyString(), anyString(), anyString());
        ActionCard card = handler.consumeNewCard();
        assertThat(card.type()).isEqualTo("HANDOVER_ISSUE");
        assertThat(card.fields()).extracting(ActionCard.Field::value)
                .contains("陳大明", "@octocat", "10/06 請假去 A 客戶端做環境建置的交接");
        assertThat(card.confirmMessage()).isEqualTo("確認建立交接 Issue");
        assertThat(card.cancelMessage()).isEqualTo("取消建立交接 Issue");
        assertThat(handler.consumeNewCard()).isNull();
        verify(log).propose(eq("dev@example.com"), eq("DEVELOPER"), eq("HANDOVER_ISSUE"), anyString(), any());
    }

    @Test
    void invalidProposalsAreRejectedWithoutADraft() {
        assertThat(handler.propose("陳大明", "bad name!", "交接內容說明")).contains("not_created", "GitHub 使用者名稱");
        assertThat(handler.propose("陳大明", "octocat", "短")).contains("not_created");
        assertThat(handler.propose("", "octocat", "交接內容說明")).contains("not_created");
        assertThat(handler.propose("陳大明", "octocat", "長".repeat(201))).contains("not_created");

        assertThat(handler.hasPendingDraft()).isFalse();
        assertThat(handler.consumeNewCard()).isNull();
    }

    @Test
    void usersWithoutAChatRoleCannotEvenDraft() {
        login("admin@example.com", "ROLE_ADMIN");

        assertThat(handler.propose("陳大明", "octocat", "交接內容說明")).contains("not_created", "員工或主管");
        assertThat(handler.hasPendingDraft()).isFalse();
    }

    @Test
    void confirmingCreatesTheIssueOnTheServerSideAndLogsIt() {
        when(tools.createHandoverTicket(true, "陳大明", "octocat", "交接內容說明")).thenReturn(CREATED);
        handler.propose("陳大明", "octocat", "交接內容說明");

        assertThat(handler.isTurn("確認建立交接 Issue", false)).isTrue();
        HandoverIssueHandler.Reply reply = handler.handle("確認建立交接 Issue");

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.answer()).contains("已建立交接 GitHub Issue", "https://github.com/t/r/issues/5", "@octocat");
        verify(tools, times(1)).createHandoverTicket(true, "陳大明", "octocat", "交接內容說明");
        verify(log).resolve(eq(7L), eq("EXECUTED"), eq("Issue #5"), any());
        assertThat(handler.hasPendingDraft()).isFalse();
    }

    @Test
    void cancellingNeverCreatesAnything() {
        handler.propose("陳大明", "octocat", "交接內容說明");

        HandoverIssueHandler.Reply reply = handler.handle("取消建立交接 Issue");

        assertThat(reply.answer()).contains("已取消");
        verify(tools, never()).createHandoverTicket(anyBoolean(), anyString(), anyString(), anyString());
        verify(log).resolve(eq(7L), eq("CANCELLED"), anyString(), any());
    }

    @Test
    void aGitHubFailureIsReportedAndLoggedAsFailed() {
        when(tools.createHandoverTicket(true, "陳大明", "octocat", "交接內容說明"))
                .thenReturn("{\"status\":\"error\",\"message\":\"GitHub Issues API returned HTTP 401.\"}");
        handler.propose("陳大明", "octocat", "交接內容說明");

        HandoverIssueHandler.Reply reply = handler.handle("確認建立交接 Issue");

        assertThat(reply.status()).isEqualTo(ChatStatus.ERROR);
        assertThat(reply.answer()).contains("建立失敗", "HTTP 401");
        verify(log).resolve(eq(7L), eq("FAILED"), anyString(), any());
    }

    @Test
    void confirmingWithoutADraftOrAfterExpiryDoesNothing() {
        assertThat(handler.handle("確認建立交接 Issue").status()).isEqualTo(ChatStatus.VALIDATION_ERROR);

        handler.propose("陳大明", "octocat", "交接內容說明");
        clock.advance(Duration.ofMinutes(11));

        assertThat(handler.hasPendingDraft()).isFalse();
        assertThat(handler.handle("確認建立交接 Issue").status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        verify(tools, never()).createHandoverTicket(anyBoolean(), anyString(), anyString(), anyString());
    }

    @Test
    void aDraftBelongsToTheUserWhoProposedIt() {
        handler.propose("陳大明", "octocat", "交接內容說明");

        login("other@example.com", "ROLE_DEVELOPER");

        assertThat(handler.hasPendingDraft()).isFalse();
        assertThat(handler.handle("確認建立交接 Issue").status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        verify(tools, never()).createHandoverTicket(anyBoolean(), anyString(), anyString(), anyString());
    }

    @Test
    void genericConfirmationsOnlyCountWhenNoItTicketDraftIsWaiting() {
        handler.propose("陳大明", "octocat", "交接內容說明");

        assertThat(handler.isTurn("確認建立", false)).isTrue();
        assertThat(handler.isTurn("確認建立", true)).isFalse();
        assertThat(handler.isTurn("確認建立交接 Issue", true)).isTrue();
        assertThat(handler.isTurn("今天天氣如何", false)).isFalse();
    }

    @Test
    void aNewProposalReplacesTheOldOneAndCancelsItsLog() {
        handler.propose("陳大明", "octocat", "第一份交接內容");
        handler.propose("陳大明", "hubot", "第二份交接內容");

        verify(log).resolve(eq(7L), eq("CANCELLED"), anyString(), any());
        assertThat(handler.consumeNewCard().fields()).extracting(ActionCard.Field::value).contains("@hubot");
    }

    /** 可以快轉的假時鐘。 */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
