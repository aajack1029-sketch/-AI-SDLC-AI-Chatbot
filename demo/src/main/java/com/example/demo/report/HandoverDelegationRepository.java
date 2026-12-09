package com.example.demo.report;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** SQL access to approved project-scoped handover delegations. */
@Repository
public class HandoverDelegationRepository {

    public record DelegationScope(String projectId, LocalDate startDate, LocalDate endDate) {}
    public record InitialDelegation(
            String delegatorAuthor,
            String delegateUid,
            String projectId,
            LocalDate startDate,
            LocalDate endDate,
            String status) {}

    private final JdbcClient jdbc;

    public HandoverDelegationRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Transactional
    public boolean createIfAbsent(InitialDelegation delegation) {
        Objects.requireNonNull(delegation, "delegation must not be null");
        if (delegation.delegatorAuthor() == null || delegation.delegatorAuthor().isBlank()
                || delegation.delegateUid() == null || delegation.delegateUid().isBlank()
                || delegation.projectId() == null || delegation.projectId().isBlank()
                || delegation.status() == null || delegation.status().isBlank()) {
            throw new IllegalArgumentException("delegation identity, project, and status must not be blank");
        }
        Objects.requireNonNull(delegation.startDate(), "startDate must not be null");
        Objects.requireNonNull(delegation.endDate(), "endDate must not be null");
        if (delegation.startDate().isAfter(delegation.endDate())) {
            throw new IllegalArgumentException("delegation startDate must not be after endDate");
        }

        Long existing = jdbc.sql("""
                SELECT COUNT(*) FROM handover_delegations
                WHERE delegator_author = :author
                  AND delegate_uid = :delegateUid
                  AND project_id = :projectId
                  AND start_date = :startDate
                  AND end_date = :endDate
                  AND status = :status
                """)
                .param("author", delegation.delegatorAuthor().trim())
                .param("delegateUid", delegation.delegateUid().trim())
                .param("projectId", delegation.projectId().trim())
                .param("startDate", Date.valueOf(delegation.startDate()))
                .param("endDate", Date.valueOf(delegation.endDate()))
                .param("status", delegation.status().trim().toUpperCase(java.util.Locale.ROOT))
                .query(Long.class)
                .single();
        if (existing != null && existing > 0) {
            return false;
        }
        jdbc.sql("""
                INSERT INTO handover_delegations
                    (delegator_author, delegate_uid, project_id, start_date, end_date, status)
                VALUES (:author, :delegateUid, :projectId, :startDate, :endDate, :status)
                """)
                .param("author", delegation.delegatorAuthor().trim())
                .param("delegateUid", delegation.delegateUid().trim())
                .param("projectId", delegation.projectId().trim())
                .param("startDate", Date.valueOf(delegation.startDate()))
                .param("endDate", Date.valueOf(delegation.endDate()))
                .param("status", delegation.status().trim().toUpperCase(java.util.Locale.ROOT))
                .update();
        return true;
    }

    /**
     * Finds projects the delegate may access for this author on the given date.
     * The delegation's start and end dates are inclusive.
     */
    public List<String> findActiveDelegations(
            String delegateUid, String delegatorAuthor, LocalDate queryDate) {
        return findActiveDelegationScopes(delegateUid, delegatorAuthor, queryDate).stream()
                .map(DelegationScope::projectId)
                .distinct()
                .sorted()
                .toList();
    }

    /** Finds the authorized projects and their exact date windows for an active delegation. */
    public List<DelegationScope> findActiveDelegationScopes(
            String delegateUid, String delegatorAuthor, LocalDate queryDate) {
        if (delegateUid == null || delegateUid.isBlank()) {
            throw new IllegalArgumentException("delegateUid must not be blank");
        }
        if (delegatorAuthor == null || delegatorAuthor.isBlank()) {
            throw new IllegalArgumentException("delegatorAuthor must not be blank");
        }
        Objects.requireNonNull(queryDate, "queryDate must not be null");

        return jdbc.sql("""
                SELECT DISTINCT project_id, start_date, end_date
                FROM handover_delegations
                WHERE delegate_uid = :delegateUid
                  AND delegator_author = :delegatorAuthor
                  AND status = 'APPROVED'
                  AND start_date <= :queryDate
                  AND end_date >= :queryDate
                ORDER BY project_id, start_date, end_date
                """)
                .param("delegateUid", delegateUid)
                .param("delegatorAuthor", delegatorAuthor)
                .param("queryDate", Date.valueOf(queryDate))
                .query((rs, rowNum) -> new DelegationScope(
                        rs.getString("project_id"),
                        rs.getDate("start_date").toLocalDate(),
                        rs.getDate("end_date").toLocalDate()))
                .list();
    }

    /** Revokes a delegation only when the authenticated delegator owns it. */
    public boolean revoke(long delegationId, String delegatorAuthor) {
        if (delegatorAuthor == null || delegatorAuthor.isBlank()) {
            throw new IllegalArgumentException("delegatorAuthor must not be blank");
        }
        return jdbc.sql("""
                UPDATE handover_delegations
                SET status = 'REVOKED'
                WHERE id = :id
                  AND delegator_author = :delegatorAuthor
                  AND status IN ('PENDING', 'APPROVED')
                """)
                .param("id", delegationId)
                .param("delegatorAuthor", delegatorAuthor.trim())
                .update() > 0;
    }
}
