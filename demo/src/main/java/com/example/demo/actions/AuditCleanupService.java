package com.example.demo.actions;

import com.example.demo.actions.AuditCleanupRepository.Request;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/**
 * 操作紀錄保留與清理 (Step 5a-3)。預設保留 {@value #DEFAULT_RETENTION_DAYS} 天
 * ({@code app.audit.retention-days})；超過的紀錄不會自動刪除，而是先建立「清理請求」，
 * <b>主管確認後才刪除</b>，確認與略過都會留稽核紀錄。刪除只針對請求當時的截止時間之前，不會多刪。
 */
@Service
public class AuditCleanupService {

    public static final int DEFAULT_RETENTION_DAYS = 45;
    static final String ACTION_TYPE = "AUDIT_CLEANUP";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final ActionLogRepository logs;
    private final AuditCleanupRepository requests;
    private final Clock clock;
    private int retentionDays = DEFAULT_RETENTION_DAYS;

    @Autowired
    public AuditCleanupService(ActionLogRepository logs, AuditCleanupRepository requests) {
        this(logs, requests, Clock.systemDefaultZone());
    }

    AuditCleanupService(ActionLogRepository logs, AuditCleanupRepository requests, Clock clock) {
        this.logs = logs;
        this.requests = requests;
        this.clock = clock;
    }

    /** 0 只給測試用 (所有既有紀錄都算過期)；仍然需要主管確認才會刪。 */
    @Value("${app.audit.retention-days:45}")
    public void setRetentionDays(int retentionDays) {
        this.retentionDays = Math.max(0, Math.min(3650, retentionDays));
    }

    public int retentionDays() {
        return retentionDays;
    }

    public Optional<Request> pending() {
        return requests.findPending();
    }

    /**
     * 檢查有沒有超過保留期限的紀錄。有的話建立 (或更新) 一筆待確認的清理請求；沒有就不建立。
     * 這個方法本身不會刪除任何東西。
     */
    public Optional<Request> proposeIfNeeded() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime cutoff = now.minusDays(retentionDays);
        int count = logs.countOlderThan(cutoff);
        Optional<Request> pending = requests.findPending();
        if (count == 0) {
            pending.ifPresent(request -> requests.decide(request.id(), AuditCleanupRepository.REJECTED,
                    "system", 0, now)); // 沒有東西可清了 (例如被手動處理過)，請求自動結案
            return Optional.empty();
        }
        if (pending.isPresent()) {
            requests.refreshPending(pending.get().id(), cutoff, count);
            return requests.findById(pending.get().id());
        }
        return Optional.of(requests.create(cutoff, count, now));
    }

    /** 主管確認：刪除請求當時截止時間之前的紀錄。 */
    public Request approve(long id, String managerEmail) {
        Request request = requireNewRequest(id);
        LocalDateTime now = LocalDateTime.now(clock);
        int deleted = logs.deleteOlderThan(request.cutoffAt());
        requests.decide(id, AuditCleanupRepository.APPROVED, managerEmail, deleted, now);
        logs.recordDone(managerEmail, "MANAGER", ACTION_TYPE,
                "清理 %s 之前的操作紀錄（刪除 %d 筆）".formatted(DAY.format(request.cutoffAt()), deleted),
                ActionLogRepository.EXECUTED, "已刪除 %d 筆".formatted(deleted), now);
        return requests.findById(id).orElseThrow();
    }

    /** 主管選擇略過：不刪除；下次排程若仍有過期紀錄會再提出。 */
    public Request reject(long id, String managerEmail) {
        Request request = requireNewRequest(id);
        LocalDateTime now = LocalDateTime.now(clock);
        requests.decide(id, AuditCleanupRepository.REJECTED, managerEmail, 0, now);
        logs.recordDone(managerEmail, "MANAGER", ACTION_TYPE,
                "略過清理 %s 之前的操作紀錄（%d 筆保留）".formatted(DAY.format(request.cutoffAt()), request.recordCount()),
                ActionLogRepository.CANCELLED, "主管略過", now);
        return requests.findById(id).orElseThrow();
    }

    private Request requireNewRequest(long id) {
        Request request = requests.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("找不到這筆清理請求。"));
        if (!AuditCleanupRepository.PENDING.equals(request.status())) {
            throw new IllegalArgumentException("這筆清理請求已經處理過了。");
        }
        return request;
    }
}
