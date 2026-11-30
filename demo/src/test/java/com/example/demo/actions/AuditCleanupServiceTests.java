package com.example.demo.actions;

import com.example.demo.ChatStatus;
import com.example.demo.actions.ActionLogRepository.Entry;
import com.example.demo.actions.AuditCleanupRepository.Request;
import com.example.demo.report.AuthorResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuditCleanupServiceTests {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 30, 10, 0);

    private EmbeddedDatabase database;
    private ActionLogRepository logs;
    private AuditCleanupRepository requests;
    private AuditCleanupService service;
    private LocalDateTime clockNow;

    private final Clock movingClock = new Clock() {
        @Override public ZoneId getZone() { return ZONE; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return clockNow.atZone(ZONE).toInstant(); }
    };

    @BeforeEach
    void setUp() {
        clockNow = NOW;
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        logs = new ActionLogRepository(database);
        requests = new AuditCleanupRepository(database);
        service = new AuditCleanupService(logs, requests, movingClock);
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    private void log(String summary, LocalDateTime at) {
        logs.propose("a@example.com", "DEVELOPER", "IT_TICKET", summary, at);
    }

    private void seed() {
        log("50 天前", NOW.minusDays(50));
        log("46 天前", NOW.minusDays(46));
        log("44 天前", NOW.minusDays(44));
        log("今天", NOW);
    }

    @Test
    void proposingOnlyCreatesARequestAndDeletesNothing() {
        seed();

        Request request = service.proposeIfNeeded().orElseThrow();

        assertThat(request.status()).isEqualTo(AuditCleanupRepository.PENDING);
        assertThat(request.recordCount()).isEqualTo(2);
        assertThat(request.cutoffAt()).isEqualTo(NOW.minusDays(45));
        assertThat(logs.list(null, 10)).hasSize(4);
        assertThat(service.pending()).isPresent();
    }

    @Test
    void proposingAgainRefreshesTheSamePendingRequestInsteadOfAddingAnother() {
        seed();
        Request first = service.proposeIfNeeded().orElseThrow();
        log("47 天前", NOW.minusDays(47));

        Request second = service.proposeIfNeeded().orElseThrow();

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(second.recordCount()).isEqualTo(3);
    }

    @Test
    void nothingIsProposedWhenNoRecordIsOldEnough() {
        log("44 天前", NOW.minusDays(44));
        log("今天", NOW);

        assertThat(service.proposeIfNeeded()).isEmpty();
        assertThat(service.pending()).isEmpty();
    }

    @Test
    void approvingDeletesOnlyTheOldRecordsAndLeavesAnAuditTrail() {
        seed();
        Request request = service.proposeIfNeeded().orElseThrow();

        Request done = service.approve(request.id(), "boss@example.com");

        assertThat(done.status()).isEqualTo(AuditCleanupRepository.APPROVED);
        assertThat(done.deletedCount()).isEqualTo(2);
        assertThat(done.decidedBy()).isEqualTo("boss@example.com");
        assertThat(logs.list(null, 10)).extracting(Entry::summary)
                .anySatisfy(summary -> assertThat(summary).contains("刪除 2 筆"))
                .contains("今天", "44 天前")
                .doesNotContain("50 天前", "46 天前");
        assertThat(logs.list("boss@example.com", 10)).singleElement().satisfies(entry -> {
            assertThat(entry.actionType()).isEqualTo("AUDIT_CLEANUP");
            assertThat(entry.status()).isEqualTo(ActionLogRepository.EXECUTED);
            assertThat(entry.actorRole()).isEqualTo("MANAGER");
        });
        assertThat(service.pending()).isEmpty();
    }

    @Test
    void aRequestCanOnlyBeDecidedOnce() {
        seed();
        Request request = service.proposeIfNeeded().orElseThrow();
        service.approve(request.id(), "boss@example.com");

        assertThatThrownBy(() -> service.approve(request.id(), "boss@example.com"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.reject(request.id(), "boss@example.com"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.approve(9999, "boss@example.com"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectingKeepsEverythingRecordsTheDecisionAndTheNextCheckProposesAgain() {
        seed();
        Request request = service.proposeIfNeeded().orElseThrow();

        Request rejected = service.reject(request.id(), "boss@example.com");

        assertThat(rejected.status()).isEqualTo(AuditCleanupRepository.REJECTED);
        assertThat(rejected.deletedCount()).isZero();
        assertThat(logs.list("a@example.com", 10)).hasSize(4);
        assertThat(logs.list("boss@example.com", 10)).singleElement()
                .satisfies(entry -> assertThat(entry.status()).isEqualTo(ActionLogRepository.CANCELLED));

        Request again = service.proposeIfNeeded().orElseThrow();
        assertThat(again.id()).isNotEqualTo(request.id());
        assertThat(again.recordCount()).isEqualTo(2);
    }

    @Test
    void approvalOnlyDeletesWhatWasShownEvenIfTimePassed() {
        seed();
        Request request = service.proposeIfNeeded().orElseThrow();
        clockNow = NOW.plusDays(10);

        Request done = service.approve(request.id(), "boss@example.com");

        assertThat(done.deletedCount()).isEqualTo(2);
        assertThat(logs.list("a@example.com", 10)).extracting(Entry::summary).contains("44 天前", "今天");
    }

    @Test
    void aZeroRetentionTreatsEverythingExistingAsExpiredButStillNeedsApproval() {
        service.setRetentionDays(0);
        log("一分鐘前", NOW.minusMinutes(1));

        Request request = service.proposeIfNeeded().orElseThrow();

        assertThat(request.recordCount()).isEqualTo(1);
        assertThat(logs.list(null, 10)).hasSize(1);
    }

    @Test
    void theRetentionSettingIsClamped() {
        service.setRetentionDays(-5);
        assertThat(service.retentionDays()).isZero();
        service.setRetentionDays(999999);
        assertThat(service.retentionDays()).isEqualTo(3650);
        service.setRetentionDays(45);
        assertThat(service.retentionDays()).isEqualTo(AuditCleanupService.DEFAULT_RETENTION_DAYS);
    }

    @Test
    void onlyManagersCanUseTheCleanupApi() {
        seed();
        AuthorResolver resolver = mock(AuthorResolver.class);
        when(resolver.resolveEmail(any())).thenReturn(Optional.of("boss@example.com"));
        AuditCleanupController controller = new AuditCleanupController(service, resolver);
        Authentication employee = new UsernamePasswordAuthenticationToken(
                "u", "p", List.of(new SimpleGrantedAuthority("ROLE_DEVELOPER")));
        Authentication manager = new UsernamePasswordAuthenticationToken(
                "m", "p", List.of(new SimpleGrantedAuthority("ROLE_MANAGER")));

        assertThatThrownBy(() -> controller.status(employee)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.run(employee)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.approve(1, employee)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.reject(1, employee)).isInstanceOf(AccessDeniedException.class);
        assertThat(logs.list(null, 10)).hasSize(4);

        AuditCleanupController.Status status = controller.run(manager).getBody();
        assertThat(status.pending()).isNotNull();
        assertThat(status.retentionDays()).isEqualTo(45);
        assertThat(controller.status(manager).getBody().pending().id()).isEqualTo(status.pending().id());

        ResponseEntity<?> approved = controller.approve(status.pending().id(), manager);
        assertThat(approved.getStatusCode().value()).isEqualTo(200);
        assertThat(logs.list(null, 10)).hasSize(3);

        ResponseEntity<?> unknown = controller.approve(9999, manager);
        assertThat(unknown.getStatusCode().value()).isEqualTo(400);
        assertThat(((AuditCleanupController.ErrorBody) unknown.getBody()).status())
                .isEqualTo(ChatStatus.VALIDATION_ERROR);
    }
}
