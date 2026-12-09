package com.example.demo.admin;

import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.UserAuthorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AdminUserServiceTests {

    private static final String ADMIN = "admin_test@example.com";

    private EmbeddedDatabase database;
    private FakeUserGateway gateway;
    private UserAuthorRepository authors;
    private ActionLogRepository log;
    private AdminUserService service;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        gateway = new FakeUserGateway();
        authors = new UserAuthorRepository(database);
        log = new ActionLogRepository(database);
        service = new AdminUserService(gateway, authors, log);
        gateway.seed(ADMIN, "ADMIN");
        gateway.seed("dev_test@example.com", "DEVELOPER");
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private static void assertKind(Runnable call, AdminException.Kind kind) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(AdminException.class,
                exception -> assertThat(exception.kind()).isEqualTo(kind));
    }

    @Test
    void createsAnAccountWithTheRoleMapsTheAuthorAndWritesAnAuditEntry() {
        AdminUser created = service.create(ADMIN, "new@example.com", "S3cretPass!", "DEVELOPER", "林小華");

        assertThat(created.roles()).containsExactly("DEVELOPER");
        assertThat(gateway.users).containsKey("new@example.com");
        assertThat(authors.findAuthor("new@example.com")).contains("林小華");
        List<ActionLogRepository.Entry> entries = log.list(ADMIN, 10);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).actionType()).isEqualTo("ADMIN_USER_CREATE");
        assertThat(entries.get(0).actorRole()).isEqualTo("ADMIN");
        assertThat(entries.get(0).status()).isEqualTo(ActionLogRepository.EXECUTED);
        assertThat(entries.get(0).summary()).contains("new@example.com", "DEVELOPER", "林小華");
    }

    @Test
    void thePasswordNeverReachesTheAuditLog() {
        service.create(ADMIN, "new@example.com", "S3cretPass!", "MANAGER", null);

        assertThat(log.list(ADMIN, 10)).noneMatch(entry ->
                entry.summary().contains("S3cretPass!") || String.valueOf(entry.resultRef()).contains("S3cretPass!"));
    }

    @Test
    void normalisesEmailAndRoleAndAllowsAnAccountWithoutAnAuthor() {
        AdminUser created = service.create(ADMIN, "  New@Example.COM ", "S3cretPass!", " manager ", "  ");

        assertThat(created.email()).isEqualTo("new@example.com");
        assertThat(created.roles()).containsExactly("MANAGER");
        assertThat(authors.findAuthor("new@example.com")).isEmpty();
    }

    @Test
    void rejectsInvalidInputBeforeTouchingFirebase() {
        assertKind(() -> service.create(ADMIN, "not-an-email", "S3cretPass!", "DEVELOPER", null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, null, "S3cretPass!", "DEVELOPER", null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", "S3cretPass!", "ROOT", null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", "S3cretPass!", null, null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", "short", "DEVELOPER", null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", null, "DEVELOPER", null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", "x".repeat(129), "DEVELOPER", null), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", "S3cretPass!", "DEVELOPER", "名".repeat(101)), AdminException.Kind.INVALID);
        assertKind(() -> service.create(ADMIN, "a@example.com", "S3cretPass!", "ADMIN", "林小華"), AdminException.Kind.INVALID);

        assertThat(gateway.createCalls).isZero();
        assertThat(log.list(ADMIN, 10)).isEmpty();
    }

    @Test
    void anExistingEmailIsAConflictAndLeavesNoAuthorMappingOrLog() {
        assertKind(() -> service.create(ADMIN, "dev_test@example.com", "S3cretPass!", "DEVELOPER", "某人"),
                AdminException.Kind.CONFLICT);

        assertThat(authors.findAuthor("dev_test@example.com")).isEmpty();
        assertThat(log.list(ADMIN, 10)).isEmpty();
    }

    @Test
    void changingARoleUpdatesTheAccountAndIsLogged() {
        AdminUser updated = service.changeRole(ADMIN, "Dev_Test@example.com", "manager");

        assertThat(updated.roles()).containsExactly("MANAGER");
        assertThat(gateway.users.get("dev_test@example.com").roles()).containsExactly("MANAGER");
        ActionLogRepository.Entry entry = log.list(ADMIN, 10).get(0);
        assertThat(entry.actionType()).isEqualTo("ADMIN_ROLE_CHANGE");
        assertThat(entry.summary()).contains("dev_test@example.com", "DEVELOPER", "MANAGER");
        assertThat(entry.resultRef()).contains("重新登入");
    }

    @Test
    void ensureRoleCorrectsTheExistingFirebaseClaimToExactlyDeveloper() {
        gateway.seed("dev5_test@example.com", "MANAGER", "DEVELOPER");

        AdminUser corrected = service.ensureRole("Dev5_Test@example.com", "developer");

        assertThat(corrected.roles()).containsExactly("DEVELOPER");
        assertThat(gateway.roleCalls).isEqualTo(1);
        assertThat(log.list(ADMIN, 10)).isEmpty();
    }

    @Test
    void ensureRoleDoesNotRewriteAnAlreadyCorrectClaim() {
        gateway.seed("dev5_test@example.com", "DEVELOPER");

        AdminUser unchanged = service.ensureRole("dev5_test@example.com", "DEVELOPER");

        assertThat(unchanged.roles()).containsExactly("DEVELOPER");
        assertThat(gateway.roleCalls).isZero();
    }

    @Test
    void anAdminCannotChangeTheirOwnRole() {
        assertKind(() -> service.changeRole(ADMIN, "Admin_Test@example.com", "DEVELOPER"), AdminException.Kind.FORBIDDEN);

        assertThat(gateway.users.get(ADMIN).roles()).containsExactly("ADMIN");
        assertThat(gateway.roleCalls).isZero();
    }

    @Test
    void unknownAccountsAndUnchangedRolesAreRejected() {
        assertKind(() -> service.changeRole(ADMIN, "ghost@example.com", "MANAGER"), AdminException.Kind.NOT_FOUND);
        assertKind(() -> service.changeRole(ADMIN, "dev_test@example.com", "DEVELOPER"), AdminException.Kind.INVALID);
        assertKind(() -> service.changeRole(ADMIN, "dev_test@example.com", "boss"), AdminException.Kind.INVALID);

        assertThat(gateway.roleCalls).isZero();
        assertThat(log.list(ADMIN, 10)).isEmpty();
    }

    @Test
    void listReturnsEveryAccountSortedByEmail() {
        assertThat(service.list()).extracting(AdminUser::email)
                .containsExactly("admin_test@example.com", "dev_test@example.com");
    }

    @Test
    void historyShowsOnlyTheCallingAdminsOwnOperationsNewestFirst() {
        service.create(ADMIN, "one@example.com", "S3cretPass!", "DEVELOPER", null);
        service.changeRole(ADMIN, "one@example.com", "MANAGER");
        service.create("other_admin@example.com", "two@example.com", "S3cretPass!", "DEVELOPER", null);

        List<ActionLogRepository.Entry> mine = service.history(ADMIN, 10);

        assertThat(mine).extracting(ActionLogRepository.Entry::actionType)
                .containsExactly("ADMIN_ROLE_CHANGE", "ADMIN_USER_CREATE");
        assertThat(service.history(null, 10)).isEmpty();
        assertThat(service.history(ADMIN, 1)).hasSize(1);
    }
}
