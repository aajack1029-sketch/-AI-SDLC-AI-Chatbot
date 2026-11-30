package com.example.demo.alerts;

import com.example.demo.alerts.AlertRepository.Alert;
import com.example.demo.analytics.StagnationService;
import com.example.demo.analytics.StagnationService.Item;
import com.example.demo.analytics.StagnationService.Reason;
import com.example.demo.report.HandoverService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 停滯提醒 (Step 4c)：排程或主管手動觸發時，用 {@link StagnationService} 偵測停滯任務並寫成提醒。
 * 同一件任務 (同一人、名稱相似) 只會有一筆未解除的提醒，不會每次排程都重複通知；
 * 任務不再停滯時自動標為 RESOLVED。偵測以系統身分 (全部同仁) 進行，讀取與確認則依登入者的權限限制。
 */
@Service
public class AlertService {

    public record RunResult(LocalDate asOf, int created, int resolved, int open) {}

    private final StagnationService stagnationService;
    private final AlertRepository repository;
    private final Clock clock;

    @Autowired
    public AlertService(StagnationService stagnationService, AlertRepository repository) {
        this(stagnationService, repository, Clock.systemDefaultZone());
    }

    AlertService(StagnationService stagnationService, AlertRepository repository, Clock clock) {
        this.stagnationService = stagnationService;
        this.repository = repository;
        this.clock = clock;
    }

    public synchronized RunResult runCheck() {
        StagnationService.Report report = stagnationService.detect("MANAGER", null, null, null);
        if (report.asOf() == null) { // 沒有任何日報資料：不要把既有提醒全部當成已解除
            return new RunResult(null, 0, 0, repository.findUnresolved().size());
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<Alert> unresolved = repository.findUnresolved();
        Set<Long> stillStagnant = new HashSet<>();
        int created = 0;
        for (Item item : report.items()) {
            Alert existing = unresolved.stream()
                    .filter(alert -> alert.author().equals(item.author())
                            && HandoverService.similar(alert.taskName(), item.taskName()))
                    .findFirst().orElse(null);
            String message = message(item);
            if (existing != null) {
                stillStagnant.add(existing.id());
                repository.refresh(existing.id(), message, item.stagnantDays(), report.asOf(), now);
            } else {
                repository.create(item.author(), item.taskName(), message, item.stagnantDays(),
                        report.asOf(), now);
                created++;
            }
        }
        int resolved = 0;
        for (Alert alert : unresolved) {
            if (!stillStagnant.contains(alert.id())) {
                repository.setStatus(alert.id(), AlertRepository.RESOLVED, now);
                resolved++;
            }
        }
        return new RunResult(report.asOf(), created, resolved, stillStagnant.size() + created);
    }

    /** 員工只看自己的；主管看全部 (或指定某人)。 */
    public List<Alert> list(String role, String requesterAuthor, String requestedAuthor, boolean includeResolved) {
        if ("MANAGER".equalsIgnoreCase(role)) {
            return repository.list(StringUtils.hasText(requestedAuthor) ? requestedAuthor.trim() : null,
                    includeResolved);
        }
        if (!"DEVELOPER".equalsIgnoreCase(role)) {
            throw new AccessDeniedException("A DEVELOPER or MANAGER role is required.");
        }
        if (!StringUtils.hasText(requesterAuthor)) {
            throw new AccessDeniedException("此登入帳號尚未對應到日報作者，無法查看提醒。");
        }
        if (StringUtils.hasText(requestedAuthor) && !requestedAuthor.trim().equals(requesterAuthor)) {
            throw new AccessDeniedException("員工只能查看自己的提醒。");
        }
        return repository.list(requesterAuthor, includeResolved);
    }

    /** 標記為已確認 (已看過)。員工只能確認自己的，主管可確認任何人的。 */
    public Alert acknowledge(long id, String role, String requesterAuthor) {
        Alert alert = repository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("找不到這則提醒。"));
        boolean manager = "MANAGER".equalsIgnoreCase(role);
        if (!manager && !alert.author().equals(requesterAuthor)) {
            throw new AccessDeniedException("員工只能確認自己的提醒。");
        }
        if (AlertRepository.OPEN.equals(alert.status())) {
            repository.setStatus(id, AlertRepository.ACKNOWLEDGED, LocalDateTime.now(clock));
        }
        return repository.findById(id).orElseThrow();
    }

    static String message(Item item) {
        StringBuilder text = new StringBuilder("【停滯提醒】%s｜%s：%d%% → %d%%，已停滯約 %d 天"
                .formatted(item.author(), item.taskName(), item.firstProgress(), item.lastProgress(),
                        item.stagnantDays()));
        if (item.reasons().contains(Reason.BLOCKED) || item.reasons().contains(Reason.CURRENTLY_BLOCKED)) {
            text.append(item.reasons().contains(Reason.BLOCKED) ? "，連續卡關" : "，目前卡關");
            if (StringUtils.hasText(item.blockerNote())) {
                text.append("（").append(item.blockerNote()).append("）");
            }
        }
        return text.toString();
    }
}
