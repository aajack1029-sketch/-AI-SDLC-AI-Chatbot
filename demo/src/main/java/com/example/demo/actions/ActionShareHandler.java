package com.example.demo.actions;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天視窗的「把我的操作紀錄分享給主管」(Step 5a-2)。員工主動要求 → agent 出確認卡片 → 按「確認分享」才開放
 * 給主管 (預設 7 天，可隨時取消)；沒有確認就什麼都不會改變。提出、確認、取消、取消分享都會寫進操作稽核紀錄。
 * 草稿只存在伺服器記憶體、綁定對話與登入帳號，10 分鐘過期。
 */
@Component
public class ActionShareHandler {

    public record Reply(String answer, ChatStatus status, ActionCard card) {
        public Reply(String answer, ChatStatus status) {
            this(answer, status, null);
        }
    }

    private record Draft(String email, Instant expiresAt, Long logId) {}

    static final String ACTION_TYPE = "ACTION_LOG_SHARE";
    static final Duration DRAFT_TTL = Duration.ofMinutes(10);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final Logger LOG = LoggerFactory.getLogger(ActionShareHandler.class);

    private final ActionLogRepository log;
    private final ActionLogShareRepository shares;
    private final AuthorResolver authorResolver;
    private final Clock clock;
    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();
    private int shareDays = 7;

    @Autowired
    public ActionShareHandler(ActionLogRepository log, ActionLogShareRepository shares,
                              AuthorResolver authorResolver) {
        this(log, shares, authorResolver, Clock.systemDefaultZone());
    }

    ActionShareHandler(ActionLogRepository log, ActionLogShareRepository shares,
                       AuthorResolver authorResolver, Clock clock) {
        this.log = log;
        this.shares = shares;
        this.authorResolver = authorResolver;
        this.clock = clock;
    }

    @Value("${app.audit.share-days:7}")
    public void setShareDays(int shareDays) {
        this.shareDays = Math.max(1, Math.min(30, shareDays));
    }

    public int shareDays() {
        return shareDays;
    }

    /** 這個對話是否有尚未過期、等待確認的分享。 */
    public boolean hasPending(String conversationId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return hasPending(conversationId, authorResolver.resolveEmail(authentication).orElse(null));
    }

    /** 草稿以「登入者 + 對話識別碼」為索引，別人拿到同一個 conversationId 也看不到、動不了。 */
    public boolean hasPending(String conversationId, String email) {
        return StringUtils.hasText(email) && pending(draftKey(conversationId, email));
    }

    private static String draftKey(String conversationId, String email) {
        return email.trim().toLowerCase(Locale.ROOT) + "|"
                + (StringUtils.hasText(conversationId) ? conversationId : "-");
    }

    private boolean pending(String key) {
        Draft draft = drafts.get(key);
        if (draft != null && !draft.expiresAt().isAfter(clock.instant())) {
            drafts.remove(key);
            logResolved(draft, ActionLogRepository.EXPIRED, "逾時未確認");
            return false;
        }
        return draft != null;
    }

    public Reply handle(String conversationId, String userQuery) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(conversationId, userQuery, authorResolver.resolveEmail(authentication).orElse(null),
                ActionActor.role(authentication));
    }

    Reply handle(String conversationId, String userQuery, String email, String role) {
        if (!StringUtils.hasText(email)) {
            return new Reply("無法辨識目前登入帳號的 email，無法分享操作紀錄。", ChatStatus.VALIDATION_ERROR);
        }
        if ("MANAGER".equals(role)) {
            return new Reply("主管不需要分享操作紀錄。員工主動分享後，你會在「🧾 操作紀錄」面板看到他們的紀錄。",
                    ChatStatus.SUCCESS);
        }
        String key = draftKey(conversationId, email);
        if (pending(key)) {
            if (ActionShareRules.isConfirmation(userQuery)) {
                return confirm(key, email);
            }
            if (ActionShareRules.isCancelOfPending(userQuery)) {
                logResolved(drafts.remove(key), ActionLogRepository.CANCELLED, "使用者取消");
                return new Reply("已取消，沒有分享任何操作紀錄。", ChatStatus.SUCCESS);
            }
        }
        if (ActionShareRules.isConfirmation(userQuery)) {
            return new Reply("目前沒有待確認的分享（可能已過期）。需要的話請再說一次「把我的操作紀錄分享給主管」。",
                    ChatStatus.VALIDATION_ERROR);
        }
        if (ActionShareRules.isRevokeRequest(userQuery)) {
            return revoke(email, role);
        }
        return propose(key, email, role);
    }

    private Reply propose(String key, String email, String role) {
        drafts.values().removeIf(old -> {
            boolean expired = !old.expiresAt().isAfter(clock.instant());
            if (expired) logResolved(old, ActionLogRepository.EXPIRED, "逾時未確認");
            return expired;
        });
        Instant expiresAt = clock.instant().plus(DRAFT_TTL);
        Draft previous = drafts.put(key, new Draft(email, expiresAt, logProposed(email, role)));
        logResolved(previous, ActionLogRepository.CANCELLED, "被新的草稿取代");
        ActionCard card = new ActionCard(ACTION_TYPE, "分享操作紀錄給主管（尚未分享）",
                List.of(new ActionCard.Field("申請人", email),
                        new ActionCard.Field("分享對象", "部門主管"),
                        new ActionCard.Field("內容", "你自己的操作紀錄（動作摘要與結果）"),
                        new ActionCard.Field("有效期間", "確認後 %d 天，隨時可以取消".formatted(shareDays))),
                expiresAt.toString(), "確認分享", "確認分享", "取消", "取消");
        return new Reply("""
                【分享操作紀錄】尚未分享
                ・申請人：%s
                ・分享對象：部門主管
                ・有效期間：確認後 %d 天，隨時可以說「取消分享操作紀錄」收回

                確認請回覆「確認分享」；要放棄請回覆「取消」。（10 分鐘內有效）"""
                .formatted(email, shareDays), ChatStatus.SUCCESS, card);
    }

    private Reply confirm(String key, String email) {
        Draft draft = drafts.remove(key);
        if (draft == null || !draft.email().equalsIgnoreCase(email)) {
            logResolved(draft, ActionLogRepository.CANCELLED, "確認者與申請人帳號不符");
            return new Reply("找不到屬於你的待確認分享，請重新提出。", ChatStatus.VALIDATION_ERROR);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime expiresAt = now.plusDays(shareDays);
        try {
            shares.share(email, now, expiresAt);
        } catch (RuntimeException exception) {
            logResolved(draft, ActionLogRepository.FAILED, "分享失敗");
            throw exception;
        }
        logResolved(draft, ActionLogRepository.EXECUTED, "分享至 " + TIME.format(expiresAt));
        return new Reply("✅ 已將你的操作紀錄分享給主管，有效至 %s。隨時可以說「取消分享操作紀錄」收回。"
                .formatted(TIME.format(expiresAt)), ChatStatus.SUCCESS);
    }

    private Reply revoke(String email, String role) {
        boolean revoked = shares.revoke(email);
        if (!revoked) {
            return new Reply("目前沒有分享中的操作紀錄。", ChatStatus.SUCCESS);
        }
        try {
            log.recordDone(email, role, ACTION_TYPE, "取消分享操作紀錄給主管", ActionLogRepository.EXECUTED,
                    "已收回", LocalDateTime.now(clock));
        } catch (RuntimeException exception) {
            LOG.warn("寫入操作稽核紀錄失敗", exception);
        }
        return new Reply("✅ 已取消分享，主管看不到你的操作紀錄了。", ChatStatus.SUCCESS);
    }

    private Long logProposed(String email, String role) {
        try {
            return log.propose(email, role, ACTION_TYPE, "分享操作紀錄給主管（%d 天）".formatted(shareDays),
                    LocalDateTime.now(clock));
        } catch (RuntimeException exception) {
            LOG.warn("寫入操作稽核紀錄失敗", exception);
            return null;
        }
    }

    private void logResolved(Draft draft, String status, String reference) {
        if (draft == null || draft.logId() == null) return;
        try {
            log.resolve(draft.logId(), status, reference, LocalDateTime.now(clock));
        } catch (RuntimeException exception) {
            LOG.warn("更新操作稽核紀錄失敗", exception);
        }
    }
}
