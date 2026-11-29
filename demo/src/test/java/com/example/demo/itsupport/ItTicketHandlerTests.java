package com.example.demo.itsupport;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ItTicketHandlerTests {

    private static final String EMAIL = "dev_test@example.com";
    private static final String CONVERSATION = "u1:c1";

    private EmbeddedDatabase database;
    private ItTicketRepository repository;
    private ItTicketHandler handler;
    private Instant now;

    /** 可手動調整時間的 Clock，用來測 10 分鐘過期。 */
    private final Clock movingClock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-11-29T02:00:00Z");
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new ItTicketRepository(database);
        handler = new ItTicketHandler(new ItSupportTools(repository, movingClock),
                mock(AuthorResolver.class), movingClock);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void firstShowsADraftAndCreatesNothingUntilConfirmed() {
        ItTicketHandler.Reply draft = handler.handle(CONVERSATION, "開 IT 工單：筆電無法連上公司 VPN", EMAIL);

        assertThat(draft.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(draft.answer()).contains("【IT 工單草稿】尚未建立", EMAIL, "網路與 VPN",
                "筆電無法連上公司 VPN", "確認建立", "取消");
        assertThat(handler.hasPendingDraft(CONVERSATION)).isTrue();
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void confirmingCreatesExactlyOneTicketAndClearsTheDraft() {
        handler.handle(CONVERSATION, "開 IT 工單：筆電無法連上公司 VPN", EMAIL);

        ItTicketHandler.Reply done = handler.handle(CONVERSATION, "確認建立", EMAIL);

        assertThat(done.answer()).contains("✅ 已建立 IT 工單 IT-", "網路與 VPN", "待處理（OPEN）");
        assertThat(repository.findByRequester(EMAIL)).hasSize(1);
        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();

        // 再說一次「確認建立」不會重複建立，也不會產生新草稿。
        ItTicketHandler.Reply again = handler.handle(CONVERSATION, "確認建立", EMAIL);
        assertThat(again.answer()).contains("沒有待確認");
        assertThat(repository.findByRequester(EMAIL)).hasSize(1);
        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();
    }

    @Test
    void cancellingDiscardsTheDraftWithoutCreatingATicket() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);

        ItTicketHandler.Reply cancelled = handler.handle(CONVERSATION, "取消", EMAIL);

        assertThat(cancelled.answer()).contains("沒有建立任何 IT 工單");
        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void aNewRequestReplacesThePendingDraft() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);
        handler.handle(CONVERSATION, "開 IT 工單：需要安裝 IntelliJ 授權", EMAIL);
        handler.handle(CONVERSATION, "確認建立", EMAIL);

        assertThat(repository.findByRequester(EMAIL)).extracting(ItTicketRepository.Ticket::summary)
                .containsExactly("需要安裝 IntelliJ 授權");
    }

    @Test
    void draftExpiresAfterTenMinutes() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);
        now = now.plus(ItTicketHandler.DRAFT_TTL).plus(Duration.ofSeconds(1));

        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();
        assertThat(handler.handle(CONVERSATION, "確認建立", EMAIL).answer()).contains("沒有待確認");
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();
    }

    @Test
    void askForDetailsWhenTheRequestHasNoProblemDescription() {
        ItTicketHandler.Reply reply = handler.handle(CONVERSATION, "開 IT 工單", EMAIL);

        assertThat(reply.answer()).contains("請描述問題");
        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();
    }

    @Test
    void anotherUserCannotConfirmSomeoneElsesDraft() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);

        ItTicketHandler.Reply reply = handler.handle(CONVERSATION, "確認建立", "other@example.com");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
        assertThat(repository.findByRequester("other@example.com")).isEmpty();
    }

    @Test
    void draftsOfDifferentConversationsAreIndependent() {
        handler.handle("u1:a", "開 IT 工單：螢幕壞了需要更換", EMAIL);

        assertThat(handler.hasPendingDraft("u1:a")).isTrue();
        assertThat(handler.hasPendingDraft("u1:b")).isFalse();
    }

    @Test
    void refusesWhenTheLoginHasNoEmailAndWhenTheDescriptionIsTooLong() {
        assertThat(handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", null).status())
                .isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(handler.handle(CONVERSATION, "開 IT 工單：" + "字".repeat(600), EMAIL).status())
                .isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(handler.hasPendingDraft(CONVERSATION)).isFalse();
    }
}
