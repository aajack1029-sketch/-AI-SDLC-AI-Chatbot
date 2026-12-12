package com.example.demo.actions;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ActionShareHandlerTests {

    private static final String EMAIL = "dev_test@example.com";
    private static final String CONVERSATION = "u1:c1";
    private static final String REQUEST = "把我的操作紀錄分享給主管";

    private EmbeddedDatabase database;
    private ActionLogRepository log;
    private ActionLogShareRepository shares;
    private ActionShareHandler handler;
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
        log = new ActionLogRepository(database);
        shares = new ActionLogShareRepository(database);
        handler = new ActionShareHandler(log, shares, mock(AuthorResolver.class), movingClock);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private LocalDateTime localNow() {
        return LocalDateTime.ofInstant(now, ZoneOffset.UTC);
    }

    @Test
    void firstShowsACardAndSharesNothingUntilConfirmed() {
        ActionShareHandler.Reply reply = handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        assertThat(reply.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(reply.card()).isNotNull();
        assertThat(reply.card().type()).isEqualTo("ACTION_LOG_SHARE");
        assertThat(reply.card().confirmMessage()).isEqualTo("確認分享");
        assertThat(reply.card().cancelMessage()).isEqualTo("取消");
        assertThat(handler.hasPending(CONVERSATION, EMAIL)).isTrue();
        assertThat(shares.findActive(EMAIL, localNow())).isEmpty();
        assertThat(log.list(null, 10)).singleElement()
                .satisfies(entry -> assertThat(entry.status()).isEqualTo(ActionLogRepository.PROPOSED));
    }

    @Test
    void confirmingSharesForTheConfiguredDaysAndIsAudited() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        ActionShareHandler.Reply done = handler.handle(CONVERSATION, "確認分享", EMAIL, "DEVELOPER");

        assertThat(done.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(done.card()).isNull();
        assertThat(shares.findActive(EMAIL, localNow())).get()
                .extracting(ActionLogShareRepository.Share::expiresAt).isEqualTo(localNow().plusDays(7));
        assertThat(log.list(null, 10)).singleElement()
                .satisfies(entry -> assertThat(entry.status()).isEqualTo(ActionLogRepository.EXECUTED));
        assertThat(handler.hasPending(CONVERSATION, EMAIL)).isFalse();
    }

    @Test
    void cancellingSharesNothingAndIsAudited() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        handler.handle(CONVERSATION, "取消", EMAIL, "DEVELOPER");

        assertThat(shares.findActive(EMAIL, localNow())).isEmpty();
        assertThat(log.list(null, 10)).singleElement()
                .satisfies(entry -> assertThat(entry.status()).isEqualTo(ActionLogRepository.CANCELLED));
    }

    @Test
    void anExpiredCardCannotBeConfirmedAndIsLoggedAsExpired() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");
        now = now.plus(ActionShareHandler.DRAFT_TTL).plusSeconds(1);

        ActionShareHandler.Reply reply = handler.handle(CONVERSATION, "確認分享", EMAIL, "DEVELOPER");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(shares.findActive(EMAIL, localNow())).isEmpty();
        assertThat(log.list(null, 10)).singleElement()
                .satisfies(entry -> assertThat(entry.status()).isEqualTo(ActionLogRepository.EXPIRED));
    }

    @Test
    void aStrayConfirmationWithoutACardDoesNothing() {
        ActionShareHandler.Reply reply = handler.handle(CONVERSATION, "確認分享", EMAIL, "DEVELOPER");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(log.list(null, 10)).isEmpty();
        assertThat(shares.findActive(EMAIL, localNow())).isEmpty();
    }

    @Test
    void revokingAnActiveShareWorksAndTellsYouWhenThereIsNone() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");
        handler.handle(CONVERSATION, "確認分享", EMAIL, "DEVELOPER");

        ActionShareHandler.Reply revoked = handler.handle(CONVERSATION, "取消分享操作紀錄", EMAIL, "DEVELOPER");

        assertThat(revoked.answer()).contains("已取消分享");
        assertThat(shares.findActive(EMAIL, localNow())).isEmpty();
        assertThat(log.list(null, 10)).hasSize(2);
        assertThat(handler.handle(CONVERSATION, "取消分享操作紀錄", EMAIL, "DEVELOPER").answer())
                .contains("目前沒有分享中的操作紀錄");
    }

    @Test
    void managersAreToldTheyDoNotNeedToShare() {
        ActionShareHandler.Reply reply = handler.handle(CONVERSATION, REQUEST, "boss@example.com", "MANAGER");

        assertThat(reply.card()).isNull();
        assertThat(handler.hasPending(CONVERSATION, EMAIL)).isFalse();
        assertThat(log.list(null, 10)).isEmpty();
    }

    @Test
    void anotherUserCannotConfirmSomeoneElsesCard() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        ActionShareHandler.Reply reply = handler.handle(CONVERSATION, "確認分享", "other@example.com", "DEVELOPER");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(shares.findActive(EMAIL, localNow())).isEmpty();
        assertThat(shares.findActive("other@example.com", localNow())).isEmpty();
        assertThat(handler.hasPending(CONVERSATION, EMAIL)).isTrue();
    }

    @Test
    void anotherUserCannotCancelSomeoneElsesCardEvenWithTheSameConversationId() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        handler.handle(CONVERSATION, "取消", "other@example.com", "DEVELOPER");

        // 對方的「取消」不會動到本人的草稿，本人仍可確認並完成分享。
        assertThat(handler.hasPending(CONVERSATION, EMAIL)).isTrue();
        ActionShareHandler.Reply done = handler.handle(CONVERSATION, "確認分享", EMAIL, "DEVELOPER");
        assertThat(done.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(shares.findActive(EMAIL, localNow())).isPresent();
    }
}
