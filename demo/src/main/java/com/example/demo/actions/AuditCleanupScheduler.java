package com.example.demo.actions;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定時檢查有沒有超過保留期限的操作紀錄。預設每天 03:00 (Asia/Taipei)，只會「提出清理請求」，不會刪除。
 * 可用 app.audit.cleanup-cron、app.audit.cleanup-zone 調整，或 app.audit.cleanup-enabled=false 關閉。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.audit.cleanup-enabled", havingValue = "true", matchIfMissing = true)
public class AuditCleanupScheduler {

    private final AuditCleanupService service;

    public AuditCleanupScheduler(AuditCleanupService service) {
        this.service = service;
    }

    @Scheduled(cron = "${app.audit.cleanup-cron:0 0 3 * * *}", zone = "${app.audit.cleanup-zone:Asia/Taipei}")
    public void runScheduledCheck() {
        try {
            service.proposeIfNeeded().ifPresentOrElse(
                    request -> log.info("操作紀錄清理請求待主管確認：{} 筆早於 {}", request.recordCount(), request.cutoffAt()),
                    () -> log.info("沒有超過保留期限的操作紀錄"));
        } catch (RuntimeException exception) {
            log.warn("操作紀錄清理檢查失敗：{}", exception.getMessage());
        }
    }
}
