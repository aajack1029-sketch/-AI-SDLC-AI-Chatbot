package com.example.demo.itsupport;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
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
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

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
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isTrue();
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void aQuestionAboutTheProcessIsAnsweredWithoutCreatingADraft() {
        ItTicketHandler.Reply answer = handler.handle(CONVERSATION,
                "IT 工單草稿會立刻建立工單嗎？什麼時候才會正式建立？", EMAIL);

        assertThat(answer.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(answer.answer()).contains("不會立刻建立", "尚未建立", "確認建立");
        assertThat(answer.card()).isNull();
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
    }

    @Test
    void confirmingCreatesExactlyOneTicketAndClearsTheDraft() {
        handler.handle(CONVERSATION, "開 IT 工單：筆電無法連上公司 VPN", EMAIL);

        ItTicketHandler.Reply done = handler.handle(CONVERSATION, "確認建立", EMAIL);

        assertThat(done.answer()).contains("✅ 已建立 IT 工單 IT-", "網路與 VPN", "待處理（OPEN）");
        assertThat(repository.findByRequester(EMAIL)).hasSize(1);
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();

        // 再說一次「確認建立」不會重複建立，也不會產生新草稿。
        ItTicketHandler.Reply again = handler.handle(CONVERSATION, "確認建立", EMAIL);
        assertThat(again.answer()).contains("沒有待確認");
        assertThat(repository.findByRequester(EMAIL)).hasSize(1);
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
    }

    @Test
    void cancellingDiscardsTheDraftWithoutCreatingATicket() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);

        ItTicketHandler.Reply cancelled = handler.handle(CONVERSATION, "取消", EMAIL);

        assertThat(cancelled.answer()).contains("沒有建立任何 IT 工單");
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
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

        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
        assertThat(handler.handle(CONVERSATION, "確認建立", EMAIL).answer()).contains("沒有待確認");
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
    }

    @Test
    void askForDetailsWhenTheRequestHasNoProblemDescription() {
        ItTicketHandler.Reply reply = handler.handle(CONVERSATION, "開 IT 工單", EMAIL);

        assertThat(reply.answer()).contains("請描述問題");
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
    }

    @Test
    void anotherUserCannotConfirmSomeoneElsesDraft() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);

        ItTicketHandler.Reply reply = handler.handle(CONVERSATION, "確認建立", "other@example.com");

        assertThat(reply.status()).isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(repository.findByRequester(EMAIL)).isEmpty();
        assertThat(repository.findByRequester("other@example.com")).isEmpty();
        // 原本的草稿沒有被對方弄掉，本人仍可確認。
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isTrue();
        assertThat(handler.hasPendingDraft(CONVERSATION, "other@example.com")).isFalse();
    }

    @Test
    void anotherUserCannotCancelSomeoneElsesDraftEvenWithTheSameConversationId() {
        handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", EMAIL);

        handler.handle(CONVERSATION, "取消", "other@example.com");

        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isTrue();
        assertThat(handler.handle(CONVERSATION, "確認建立", EMAIL).answer()).contains("已建立");
    }

    @Test
    void draftsOfDifferentConversationsAreIndependent() {
        handler.handle("u1:a", "開 IT 工單：螢幕壞了需要更換", EMAIL);

        assertThat(handler.hasPendingDraft("u1:a", EMAIL)).isTrue();
        assertThat(handler.hasPendingDraft("u1:b", EMAIL)).isFalse();
    }

    @Test
    void refusesWhenTheLoginHasNoEmailAndWhenTheDescriptionIsTooLong() {
        assertThat(handler.handle(CONVERSATION, "開 IT 工單：螢幕壞了需要更換", null).status())
                .isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(handler.handle(CONVERSATION, "開 IT 工單：" + "字".repeat(600), EMAIL).status())
                .isEqualTo(ChatStatus.VALIDATION_ERROR);
        assertThat(handler.hasPendingDraft(CONVERSATION, EMAIL)).isFalse();
    }

    // ---- Step 5e：同步 GitHub Issue ----

    private ItTicketHandler handlerWithGitHub(MockRestServiceServer[] serverOut) {
        RestClient.Builder builder = RestClient.builder();
        serverOut[0] = MockRestServiceServer.bindTo(builder).build();
        TicketIssueSync sync = new TicketIssueSync(builder, true, "t", "team/sim-tickets");
        ItTicketHandler withSync = new ItTicketHandler(new ItSupportTools(repository, movingClock),
                mock(AuthorResolver.class), movingClock);
        withSync.setIssueSync(sync, repository);
        return withSync;
    }

    @Test
    void confirmingAlsoOpensAGitHubIssueAndRemembersItsUrl() {
        MockRestServiceServer[] server = new MockRestServiceServer[1];
        ItTicketHandler withSync = handlerWithGitHub(server);
        server[0].expect(requestTo("https://api.github.com/repos/team/sim-tickets/issues"))
                .andRespond(withSuccess("{\"number\":3,\"html_url\":\"https://github.com/team/sim-tickets/issues/3\"}",
                        MediaType.APPLICATION_JSON));
        withSync.handle(CONVERSATION, "開 IT 工單：筆電無法連上公司 VPN", EMAIL);

        ItTicketHandler.Reply done = withSync.handle(CONVERSATION, "確認建立", EMAIL);

        assertThat(done.answer()).contains("已建立 IT 工單 IT-0001", "GitHub Issue：https://github.com/team/sim-tickets/issues/3");
        assertThat(repository.findIssueUrl(1)).contains("https://github.com/team/sim-tickets/issues/3");
        server[0].verify();
    }

    @Test
    void aGitHubFailureNeverStopsTheTicketFromBeingCreated() {
        MockRestServiceServer[] server = new MockRestServiceServer[1];
        ItTicketHandler withSync = handlerWithGitHub(server);
        server[0].expect(requestTo("https://api.github.com/repos/team/sim-tickets/issues"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        withSync.handle(CONVERSATION, "開 IT 工單：筆電無法連上公司 VPN", EMAIL);

        ItTicketHandler.Reply done = withSync.handle(CONVERSATION, "確認建立", EMAIL);

        assertThat(done.status()).isEqualTo(ChatStatus.SUCCESS);
        assertThat(done.answer()).contains("已建立 IT 工單 IT-0001", "GitHub 同步失敗", "工單已建立");
        assertThat(repository.findByRequester(EMAIL)).hasSize(1);
        assertThat(repository.findIssueUrl(1)).isEmpty();
    }

    @Test
    void withoutTheSyncFeatureTheReplyHasNoGitHubLine() {
        handler.handle(CONVERSATION, "開 IT 工單：筆電無法連上公司 VPN", EMAIL);

        assertThat(handler.handle(CONVERSATION, "確認建立", EMAIL).answer()).doesNotContain("GitHub");
    }
}
