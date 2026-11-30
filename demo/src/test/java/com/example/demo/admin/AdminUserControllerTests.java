package com.example.demo.admin;

import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.UserAuthorRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AdminUserControllerTests {

    private static final String ADMIN = "admin_test@example.com";

    private EmbeddedDatabase database;
    private FakeUserGateway gateway;
    private AdminUserController controller;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        gateway = new FakeUserGateway();
        gateway.seed(ADMIN, "ADMIN");
        gateway.seed("dev_test@example.com", "DEVELOPER");
        controller = new AdminUserController(
                new AdminUserService(gateway, new UserAuthorRepository(database), new ActionLogRepository(database)),
                mock(AuthorResolver.class));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private static String errorOf(ResponseEntity<?> response) {
        return ((AdminUserController.ErrorBody) response.getBody()).error();
    }

    @Test
    void listsUsersAndCreatesAccounts() {
        assertThat(controller.users().getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<?> created = controller.create(ADMIN,
                new AdminUserController.CreateRequest("new@example.com", "S3cretPass!", "DEVELOPER", "林小華"));

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((AdminUser) created.getBody()).email()).isEqualTo("new@example.com");
    }

    @Test
    void mapsEveryFailureKindToItsStatus() {
        ResponseEntity<?> invalid = controller.create(ADMIN,
                new AdminUserController.CreateRequest("bad", "S3cretPass!", "DEVELOPER", null));
        ResponseEntity<?> conflict = controller.create(ADMIN,
                new AdminUserController.CreateRequest("dev_test@example.com", "S3cretPass!", "DEVELOPER", null));
        ResponseEntity<?> missing = controller.changeRole(ADMIN,
                new AdminUserController.RoleRequest("ghost@example.com", "MANAGER"));
        ResponseEntity<?> self = controller.changeRole(ADMIN, new AdminUserController.RoleRequest(ADMIN, "MANAGER"));

        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(errorOf(invalid)).contains("Email");
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(self.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(AdminUserController.statusOf(AdminException.Kind.UNAVAILABLE)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void changesARole() {
        ResponseEntity<?> response = controller.changeRole(ADMIN,
                new AdminUserController.RoleRequest("dev_test@example.com", "MANAGER"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(gateway.users.get("dev_test@example.com").roles()).containsExactly("MANAGER");
    }

    @Test
    void reportsServiceUnavailableWhenTheAdminFeatureIsSwitchedOff() {
        AdminUserController disabled = new AdminUserController(
                new AdminUserService(new FirebaseAdminGateway(false, "demo-project"),
                        new UserAuthorRepository(database), new ActionLogRepository(database)),
                mock(AuthorResolver.class));

        ResponseEntity<?> response = disabled.users();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(errorOf(response)).contains("app.admin.enabled=true");
    }
}
