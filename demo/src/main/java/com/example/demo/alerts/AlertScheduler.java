package com.example.demo.alerts;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定時停滯偵測。預設每週一到週五 09:30 (Asia/Taipei) 執行；可用 app.alerts.cron、app.alerts.zone 調整，
 * 或用 app.alerts.enabled=false 關閉。排程失敗只記 log，不影響其他功能。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.alerts.enabled", havingValue = "true", matchIfMissing = true)
public class AlertScheduler {

    private final AlertService alertService;

    public AlertScheduler(AlertService alertService) {
        this.alertService = alertService;
    }

    @Scheduled(cron = "${app.alerts.cron:0 30 9 * * MON-FRI}", zone = "${app.alerts.zone:Asia/Taipei}")
    public void runScheduledCheck() {
        try {
            AlertService.RunResult result = alertService.runCheck();
            log.info("排程停滯偵測完成：基準日 {}，新增 {}、解除 {}、未解除共 {}",
                    result.asOf(), result.created(), result.resolved(), result.open());
        } catch (RuntimeException exception) {
            log.warn("排程停滯偵測失敗：{}", exception.getMessage());
        }
    }
}
