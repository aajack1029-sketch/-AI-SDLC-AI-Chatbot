package com.example.demo.itsupport;

import com.example.demo.ChatStatus;
import com.example.demo.report.AuthorResolver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天視窗的 IT 工單流程 (Step 3c)：先整理草稿 → 使用者回覆「確認建立」才寫入 → 「取消」則丟棄。
 * 草稿只存在伺服器記憶體、綁定對話與登入帳號，10 分鐘過期；沒有確認就不會建立任何工單。
 * (完整的確認卡片與稽核紀錄在 Step 4。)
 */
@Component
public class ItTicketHandler {

    public record Reply(String answer, ChatStatus status) {}

    private record Draft(String email, String category, String summary, Instant expiresAt) {}

    static final Duration DRAFT_TTL = Duration.ofMinutes(10);
    private static final int MIN_DESCRIPTION_LENGTH = 4;

    private final ItSupportTools tools;
    private final AuthorResolver authorResolver;
    private final Clock clock;
    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();

    @Autowired
    public ItTicketHandler(ItSupportTools tools, AuthorResolver authorResolver) {
        this(tools, authorResolver, Clock.systemDefaultZone());
    }

    ItTicketHandler(ItSupportTools tools, AuthorResolver authorResolver, Clock clock) {
        this.tools = tools;
        this.authorResolver = authorResolver;
        this.clock = clock;
    }

    /** 這個對話是否有尚未過期、等待確認的草稿。 */
    public boolean hasPendingDraft(String conversationId) {
        Draft draft = conversationId == null ? null : drafts.get(conversationId);
        if (draft != null && !draft.expiresAt().isAfter(clock.instant())) {
            drafts.remove(conversationId);
            return false;
        }
        return draft != null;
    }

    public Reply handle(String conversationId, String userQuery) {
        return handle(conversationId, userQuery, authorResolver.resolveEmail(
                SecurityContextHolder.getContext().getAuthentication()).orElse(null));
    }

    Reply handle(String conversationId, String userQuery, String email) {
        if (!StringUtils.hasText(email)) {
            return new Reply("無法辨識目前登入帳號的 email，無法建立 IT 工單。", ChatStatus.VALIDATION_ERROR);
        }
        String key = StringUtils.hasText(conversationId) ? conversationId : email;
        if (hasPendingDraft(key)) {
            if (ItTicketRules.isConfirmation(userQuery)) {
                return confirm(key, email);
            }
            if (ItTicketRules.isCancellation(userQuery)) {
                drafts.remove(key);
                return new Reply("已取消，沒有建立任何 IT 工單。", ChatStatus.SUCCESS);
            }
        }
        if (ItTicketRules.isConfirmation(userQuery) || ItTicketRules.isCancellation(userQuery)) {
            return new Reply("目前沒有待確認的 IT 工單（草稿可能已過期）。需要的話請重新說明問題。",
                    ChatStatus.VALIDATION_ERROR);
        }
        return propose(key, email, userQuery);
    }

    private Reply propose(String key, String email, String userQuery) {
        String description = ItTicketRules.extractDescription(userQuery);
        boolean noDetail = description.length() < MIN_DESCRIPTION_LENGTH
                || ItTicketRules.isRequest(description) && description.length() < 12;
        if (noDetail) {
            return new Reply("可以幫你開 IT 工單。請描述問題，例如：「開 IT 工單：筆電無法連上公司 VPN」。",
                    ChatStatus.SUCCESS);
        }
        if (description.length() > ItSupportTools.MAX_SUMMARY_LENGTH) {
            return new Reply("問題描述太長（上限 %d 字），請縮短後再說一次。"
                    .formatted(ItSupportTools.MAX_SUMMARY_LENGTH), ChatStatus.VALIDATION_ERROR);
        }
        String category = ItTicketRules.categorize(description);
        drafts.values().removeIf(old -> !old.expiresAt().isAfter(clock.instant())); // 順手清掉過期草稿
        drafts.put(key, new Draft(email, category, description, clock.instant().plus(DRAFT_TTL)));
        return new Reply("""
                【IT 工單草稿】尚未建立
                ・申請人：%s
                ・分類：%s
                ・問題描述：%s

                確認無誤請回覆「確認建立」，我才會送出；要放棄請回覆「取消」。（10 分鐘內有效）"""
                .formatted(email, category, description), ChatStatus.SUCCESS);
    }

    private Reply confirm(String key, String email) {
        Draft draft = drafts.remove(key);
        if (draft == null || !draft.email().equalsIgnoreCase(email)) {
            return new Reply("找不到屬於你的待確認工單，請重新說明問題。", ChatStatus.VALIDATION_ERROR);
        }
        ItTicketRepository.Ticket ticket = tools.createItSupportTicket(
                true, draft.email(), draft.category(), draft.summary());
        if (ticket == null) {
            return new Reply("工單建立失敗，請稍後再試或直接聯絡 IT 窗口。", ChatStatus.VALIDATION_ERROR);
        }
        return new Reply("✅ 已建立 IT 工單 %s\n・分類：%s\n・問題描述：%s\n・狀態：待處理（OPEN）"
                .formatted(ticket.code(), ticket.category(), ticket.summary()), ChatStatus.SUCCESS);
    }
}
