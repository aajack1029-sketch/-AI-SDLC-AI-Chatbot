package com.example.demo.report;

import com.example.demo.actions.ActionLogRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Objects;

/** Writes one completed audit entry for each project in a successful delegated read. */
@Service
public class HandoverReadAuditService {

    private final ActionLogRepository actionLogRepository;
    private final Clock clock;

    @Autowired
    public HandoverReadAuditService(ActionLogRepository actionLogRepository) {
        this(actionLogRepository, Clock.systemDefaultZone());
    }

    HandoverReadAuditService(ActionLogRepository actionLogRepository, Clock clock) {
        this.actionLogRepository = actionLogRepository;
        this.clock = clock;
    }

    @Transactional
    public void recordSuccessfulRead(
            String delegateEmail, String delegateUid, String delegatorAuthor, Collection<String> projectIds) {
        if (!StringUtils.hasText(delegateEmail) || !StringUtils.hasText(delegateUid)
                || !StringUtils.hasText(delegatorAuthor)) {
            throw new IllegalStateException("無法識別代理人或委託人，無法記錄交接查詢稽核。");
        }
        Objects.requireNonNull(projectIds, "projectIds must not be null");
        LocalDateTime queryTime = LocalDateTime.now(clock);
        projectIds.stream()
                .filter(StringUtils::hasText)
                .distinct()
                .sorted()
                .forEach(projectId -> actionLogRepository.recordHandoverRead(
                        delegateEmail, delegateUid, delegatorAuthor, projectId, queryTime));
    }
}
