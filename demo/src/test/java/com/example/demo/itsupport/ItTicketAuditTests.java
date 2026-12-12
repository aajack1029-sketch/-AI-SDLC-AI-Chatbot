package com.example.demo.itsupport;

import com.example.demo.actions.ActionCard;
import com.example.demo.actions.ActionLogRepository;
import com.example.demo.actions.ActionLogRepository.Entry;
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

/** Step 4d：IT 工單流程的確認卡片與稽核紀錄。 */
class ItTicketAuditTests {

    private static final String EMAIL = "dev_test@example.com";
    private static final String CONVERSATION = "u1:c1";
    private static final String REQUEST = "開 IT 工單：筆電無法連上公司 VPN";

    private EmbeddedDatabase database;
    private ItTicketRepository tickets;
    private ActionLogRepository log;
    private ItTicketHandler handler;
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
        tickets = new ItTicketRepository(database);
        log = new ActionLogRepository(database);
        handler = new ItTicketHandler(new ItSupportTools(tickets, movingClock), mock(AuthorResolver.class),
                movingClock);
        handler.setActionLog(log);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private Entry onlyEntry() {
        assertThat(log.list(null, 10)).hasSize(1);
        return log.list(null, 10).get(0);
    }

    @Test
    void proposalReturnsAConfirmationCardAndIsLoggedAsProposed() {
        ItTicketHandler.Reply reply = handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        assertThat(reply.card()).isNotNull();
        assertThat(reply.card().type()).isEqualTo("IT_TICKET");
        assertThat(reply.card().confirmMessage()).isEqualTo("確認建立");
        assertThat(reply.card().cancelMessage()).isEqualTo("取消");
        assertThat(reply.card().fields()).extracting(ActionCard.Field::label)
                .containsExactly("申請人", "分類", "問題描述");
        assertThat(reply.card().expiresAt()).isEqualTo("2026-11-30T02:10:00Z");
        assertThat(onlyEntry().status()).isEqualTo(ActionLogRepository.PROPOSED);
        assertThat(onlyEntry().actorRole()).isEqualTo("DEVELOPER");
        assertThat(tickets.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void theCardsOwnButtonMessagesDriveTheSameConfirmationFlow() {
        ItTicketHandler.Reply draft = handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        ItTicketHandler.Reply done = handler.handle(CONVERSATION, draft.card().confirmMessage(), EMAIL, "DEVELOPER");

        assertThat(done.card()).isNull();
        assertThat(tickets.findByRequester(EMAIL)).hasSize(1);
        assertThat(onlyEntry().status()).isEqualTo(ActionLogRepository.EXECUTED);
        assertThat(onlyEntry().resultRef()).isEqualTo(tickets.findByRequester(EMAIL).get(0).code());
    }

    @Test
    void cancellingIsLoggedAndCreatesNothing() {
        ItTicketHandler.Reply draft = handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");

        handler.handle(CONVERSATION, draft.card().cancelMessage(), EMAIL, "DEVELOPER");

        assertThat(onlyEntry().status()).isEqualTo(ActionLogRepository.CANCELLED);
        assertThat(tickets.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void anExpiredDraftIsLoggedAsExpired() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");
        now = now.plus(ItTicketHandler.DRAFT_TTL).plus(Duration.ofSeconds(1));

        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();

        assertThat(onlyEntry().status()).isEqualTo(ActionLogRepository.EXPIRED);
    }

    @Test
    void aNewDraftReplacesTheOldOneAndTheOldOneIsClosed() {
        handler.handle(CONVERSATION, REQUEST, EMAIL, "DEVELOPER");
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL, "DEVELOPER");

        assertThat(log.list(null, 10)).extracting(Entry::status)
                .containsExactly(ActionLogRepository.PROPOSED, ActionLogRepository.CANCELLED);
    }

    @Test
    void aStrayConfirmationWithoutDraftIsNotLoggedAndCreatesNothing() {
        ItTicketHandler.Reply reply = handler.handle(CONVERSATION, "確認建立", EMAIL, "DEVELOPER");

        assertThat(reply.card()).isNull();
        assertThat(log.list(null, 10)).isEmpty();
        assertThat(tickets.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void theFlowStillWorksWithoutAnAuditRepository() {
        ItTicketHandler plain = new ItTicketHandler(new ItSupportTools(tickets, movingClock),
                mock(AuthorResolver.class), movingClock);

        plain.handle(CONVERSATION, REQUEST, EMAIL);
        plain.handle(CONVERSATION, "確認建立", EMAIL);

        assertThat(tickets.findByRequester(EMAIL)).hasSize(1);
        assertThat(log.list(null, 10)).isEmpty();
    }
}
