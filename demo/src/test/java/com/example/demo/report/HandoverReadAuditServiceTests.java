package com.example.demo.report;

import com.example.demo.actions.ActionLogRepository;
import com.example.demo.actions.ActionLogRepository.Entry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HandoverReadAuditServiceTests {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 14, 0);

    private EmbeddedDatabase database;
    private ActionLogRepository actionLogRepository;
    private HandoverReadAuditService auditService;

    @BeforeEach
    void setUp() {
        database = new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .addScript("classpath:schema.sql")
                .build();
        actionLogRepository = new ActionLogRepository(database);
        auditService = new HandoverReadAuditService(
                actionLogRepository, Clock.fixed(NOW.atZone(ZoneId.systemDefault()).toInstant(),
                        ZoneId.systemDefault()));
    }

    @AfterEach
    void tearDown() {
        database.shutdown();
    }

    @Test
    void recordsOneCompletedAuditEntryPerDistinctAuthorizedProject() {
        auditService.recordSuccessfulRead("delegate@example.com", "firebase-uid", "委託人",
                List.of("project-b", "project-a", "project-a"));

        List<Entry> entries = actionLogRepository.list("delegate@example.com", 10);
        assertThat(entries).hasSize(2);
        assertThat(entries).extracting(Entry::actionType)
                .containsOnly(ActionLogRepository.HANDOVER_READ);
        assertThat(entries).extracting(Entry::status).containsOnly(ActionLogRepository.EXECUTED);
        assertThat(entries).extracting(Entry::summary).containsExactly(
                "delegate_uid=firebase-uid; delegator_author=委託人; project_id=project-b",
                "delegate_uid=firebase-uid; delegator_author=委託人; project_id=project-a");
        assertThat(entries).extracting(Entry::resultRef).containsExactly("project-b", "project-a");
        assertThat(entries).extracting(Entry::createdAt).containsOnly(NOW);
    }

    @Test
    void refusesToRecordReadWhenDelegateIdentityIsMissing() {
        assertThatThrownBy(() -> auditService.recordSuccessfulRead(
                "delegate@example.com", null, "委託人", List.of("project-a")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(actionLogRepository.list(null, 10)).isEmpty();
    }
}
