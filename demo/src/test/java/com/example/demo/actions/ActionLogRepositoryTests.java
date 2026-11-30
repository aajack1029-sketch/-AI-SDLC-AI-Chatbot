package com.example.demo.actions;

import com.example.demo.actions.ActionLogRepository.Entry;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.access.AccessDeniedException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ActionLogRepositoryTests {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 10, 0);

    private EmbeddedDatabase database;
    private ActionLogRepository repository;
    private ActionLogShareRepository shares;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        repository = new ActionLogRepository(database);
        shares = new ActionLogShareRepository(database);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void recordsAProposalAndLaterResolvesItOnce() {
        long id = repository.propose("Dev_Test@Example.com", "DEVELOPER", "IT_TICKET", "建立 IT 工單", NOW);

        assertThat(repository.list(null, 10)).singleElement().satisfies(entry -> {
            assertThat(entry.status()).isEqualTo(ActionLogRepository.PROPOSED);
            assertThat(entry.actorEmail()).isEqualTo("dev_test@example.com");
            assertThat(entry.resultRef()).isNull();
        });

        assertThat(repository.resolve(id, ActionLogRepository.EXECUTED, "IT-0001", NOW.plusMinutes(1))).isTrue();
        assertThat(repository.resolve(id, ActionLogRepository.CANCELLED, "太晚了", NOW.plusMinutes(2))).isFalse();

        Entry entry = repository.list(null, 10).get(0);
        assertThat(entry.status()).isEqualTo(ActionLogRepository.EXECUTED);
        assertThat(entry.resultRef()).isEqualTo("IT-0001");
        assertThat(entry.updatedAt()).isEqualTo(NOW.plusMinutes(1));
    }

    @Test
    void listsNewestFirstAndFiltersByActor() {
        repository.propose("a@example.com", "DEVELOPER", "IT_TICKET", "第一筆", NOW);
        repository.propose("b@example.com", "DEVELOPER", "IT_TICKET", "第二筆", NOW);
        repository.propose("a@example.com", "DEVELOPER", "IT_TICKET", "第三筆", NOW);

        assertThat(repository.list(null, 10)).extracting(Entry::summary).containsExactly("第三筆", "第二筆", "第一筆");
        assertThat(repository.list("A@example.com", 10)).extracting(Entry::summary).containsExactly("第三筆", "第一筆");
        assertThat(repository.list(null, 2)).hasSize(2);
    }

    @Test
    void truncatesOverlongText() {
        repository.propose("a@example.com", "DEVELOPER", "IT_TICKET", "字".repeat(1000), NOW);

        assertThat(repository.list(null, 1).get(0).summary()).hasSize(ActionLogRepository.MAX_SUMMARY);
    }

    @Test
    void employeesOnlySeeTheirOwnEntries() {
        repository.propose("a@example.com", "DEVELOPER", "IT_TICKET", "A 的", NOW);
        repository.propose("b@example.com", "DEVELOPER", "IT_TICKET", "B 的", NOW);
        ActionLogController controller = controller(NOW);

        assertThat(controller.listFor(false, "a@example.com", 30)).extracting(Entry::summary).containsExactly("A 的");
        assertThatThrownBy(() -> controller.listFor(false, null, 30)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void managersSeeTheirOwnPlusOnlyEmployeesWhoSharedAndOnlyWhileTheShareIsActive() {
        repository.propose("a@example.com", "DEVELOPER", "IT_TICKET", "A 的", NOW);
        repository.propose("b@example.com", "DEVELOPER", "IT_TICKET", "B 的", NOW);
        repository.propose("boss@example.com", "MANAGER", "IT_TICKET", "主管自己的", NOW);
        ActionLogController controller = controller(NOW.plusDays(1));

        assertThat(controller.listFor(true, "boss@example.com", 30)).extracting(Entry::summary)
                .containsExactly("主管自己的");

        shares.share("a@example.com", NOW, NOW.plusDays(7));
        assertThat(controller.listFor(true, "boss@example.com", 30)).extracting(Entry::summary)
                .containsExactly("主管自己的", "A 的");
        assertThat(controller.listFor(true, null, 30)).extracting(Entry::summary).containsExactly("A 的");

        assertThat(controller(NOW.plusDays(8)).listFor(true, "boss@example.com", 30)).extracting(Entry::summary)
                .containsExactly("主管自己的");

        assertThat(shares.revoke("a@example.com")).isTrue();
        assertThat(shares.revoke("a@example.com")).isFalse();
        assertThat(controller.listFor(true, "boss@example.com", 30)).extracting(Entry::summary)
                .containsExactly("主管自己的");
    }

    @Test
    void sharingAgainReplacesTheOldExpiry() {
        shares.share("a@example.com", NOW, NOW.plusDays(1));
        shares.share("A@example.com", NOW, NOW.plusDays(7));

        assertThat(shares.findActive("a@example.com", NOW.plusDays(3))).get()
                .extracting(ActionLogShareRepository.Share::expiresAt).isEqualTo(NOW.plusDays(7));
        assertThat(shares.findActive("a@example.com", NOW.plusDays(8))).isEmpty();
    }

    @Test
    void employeesCanRevokeTheirOwnShareAndItIsAudited() {
        shares.share("a@example.com", NOW, NOW.plusDays(7));
        ActionLogController controller = controller(NOW.plusDays(1));

        assertThat(controller.statusFor("DEVELOPER", "a@example.com").shared()).isTrue();
        assertThat(controller.statusFor("MANAGER", "boss@example.com").shared()).isFalse();

        assertThat(controller.revoke("DEVELOPER", "a@example.com").shared()).isFalse();

        assertThat(controller.statusFor("DEVELOPER", "a@example.com").shared()).isFalse();
        assertThat(repository.list("a@example.com", 10)).singleElement().satisfies(entry -> {
            assertThat(entry.actionType()).isEqualTo("ACTION_LOG_SHARE");
            assertThat(entry.status()).isEqualTo(ActionLogRepository.EXECUTED);
        });
        assertThatThrownBy(() -> controller.revoke("MANAGER", "boss@example.com"))
                .isInstanceOf(AccessDeniedException.class);
    }

    private ActionLogController controller(LocalDateTime now) {
        return new ActionLogController(repository, shares, mock(AuthorResolver.class),
                Clock.fixed(now.atZone(ZoneId.systemDefault()).toInstant(), ZoneId.systemDefault()));
    }
}
