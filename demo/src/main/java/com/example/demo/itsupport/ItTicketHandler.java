package com.example.demo.itsupport;

import com.example.demo.ChatStatus;
import com.example.demo.actions.ActionCard;
import com.example.demo.actions.ActionLogRepository;
import com.example.demo.report.AuthorResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 聊天視窗的 IT 工單流程 (Step 3c)：先整理草稿 → 使用者回覆「確認建立」才寫入 → 「取消」則丟棄。
 * 草稿只存在伺服器記憶體、綁定對話與登入帳號，10 分鐘過期；沒有確認就不會建立任何工單。
 * Step 4d：回覆附上「確認卡片」(前端按鈕等同送出「確認建立」／「取消」)，並把提出、確認、取消、逾時、失敗
 * 都寫進 agent_action_logs 稽核紀錄。
 */
@Component
public class ItTicketHandler {

    public record Reply(String answer, ChatStatus status, ActionCard card) {
        public Reply(String answer, ChatStatus status) {
            this(answer, status, null);
        }
    }

    private record Draft(String email, String category, String summary, Instant expiresAt, Long logId) {}

    static final String ACTION_TYPE = "IT_TICKET";
    private static final Logger LOG = LoggerFactory.getLogger(ItTicketHandler.class);

    static final String PROCESS_ANSWER = """
            不會立刻建立。我會先整理成「IT 工單草稿」，畫面標示「尚未建立」，只有你在同一個對話中回覆「確認建立」（或按確認卡片）才會正式建立；\
            回覆「取消」或超過 10 分鐘沒有確認，都不會建立任何工單。每次提出、確認、取消、逾時都會寫入操作紀錄。
            要開工單請直接說，例如：「開 IT 工單：筆電無法連上公司 VPN」。""";

    static final Duration DRAFT_TTL = Duration.ofMinutes(10);
    private static final int MIN_DESCRIPTION_LENGTH = 4;

    private final ItSupportTools tools;
    private final AuthorResolver authorResolver;
    private final Clock clock;
    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();
    private ActionLogRepository actionLog;
    private TicketIssueSync issueSync;
    private ItTicketRepository ticketRepository;

    @Autowired
    public ItTicketHandler(ItSupportTools tools, AuthorResolver authorResolver) {
        this(tools, authorResolver, Clock.systemDefaultZone());
    }

    ItTicketHandler(ItSupportTools tools, AuthorResolver authorResolver, Clock clock) {
        this.tools = tools;
        this.authorResolver = authorResolver;
        this.clock = clock;
    }

    @Autowired(required = false)
    public void setActionLog(ActionLogRepository actionLog) {
        this.actionLog = actionLog;
    }

    /** Step 5e：工單建立後同步開 GitHub Issue；沒有注入或功能關閉時完全不影響原本流程。 */
    @Autowired(required = false)
    public void setIssueSync(TicketIssueSync issueSync, ItTicketRepository ticketRepository) {
        this.issueSync = issueSync;
        this.ticketRepository = ticketRepository;
    }

    /** 這個對話是否有尚未過期、等待確認的草稿。 */
    public boolean hasPendingDraft(String conversationId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return hasPendingDraft(conversationId, authorResolver.resolveEmail(authentication).orElse(null));
    }

    /** 草稿以「登入者 + 對話識別碼」為索引，別人拿到同一個 conversationId 也看不到、動不了。 */
    public boolean hasPendingDraft(String conversationId, String email) {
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
                roleOf(authentication));
    }

    Reply handle(String conversationId, String userQuery, String email) {
        return handle(conversationId, userQuery, email, "UNKNOWN");
    }

    Reply handle(String conversationId, String userQuery, String email, String role) {
        if (!StringUtils.hasText(email)) {
            return new Reply("無法辨識目前登入帳號的 email，無法建立 IT 工單。", ChatStatus.VALIDATION_ERROR);
        }
        String key = draftKey(conversationId, email);
        if (pending(key)) {
            if (ItTicketRules.isConfirmation(userQuery)) {
                return confirm(key, email);
            }
            if (ItTicketRules.isCancellation(userQuery)) {
                Draft cancelled = drafts.remove(key);
                logResolved(cancelled, ActionLogRepository.CANCELLED, "使用者取消");
                return new Reply("已取消，沒有建立任何 IT 工單。", ChatStatus.SUCCESS);
            }
        }
        if (ItTicketRules.isConfirmation(userQuery) || ItTicketRules.isCancellation(userQuery)) {
            return new Reply("目前沒有待確認的 IT 工單（草稿可能已過期）。需要的話請重新說明問題。",
                    ChatStatus.VALIDATION_ERROR);
        }
        if (ItTicketRules.isProcessQuestion(userQuery)) {
            return new Reply(PROCESS_ANSWER, ChatStatus.SUCCESS);
        }
        return propose(key, email, role, userQuery);
    }

    private Reply propose(String key, String email, String role, String userQuery) {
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
        drafts.values().removeIf(old -> {                        // 順手清掉過期草稿
            boolean expired = !old.expiresAt().isAfter(clock.instant());
            if (expired) logResolved(old, ActionLogRepository.EXPIRED, "逾時未確認");
            return expired;
        });
        Instant expiresAt = clock.instant().plus(DRAFT_TTL);
        Draft previous = drafts.put(key, new Draft(email, category, description, expiresAt,
                logProposed(email, role, category, description)));
        logResolved(previous, ActionLogRepository.CANCELLED, "被新的草稿取代");
        ActionCard card = new ActionCard(ACTION_TYPE, "建立 IT 工單（尚未送出）",
                List.of(new ActionCard.Field("申請人", email), new ActionCard.Field("分類", category),
                        new ActionCard.Field("問題描述", description)),
                expiresAt.toString(), "確認建立", "確認建立", "取消", "取消");
        return new Reply("""
                【IT 工單草稿】尚未建立
                ・申請人：%s
                ・分類：%s
                ・問題描述：%s

                確認無誤請回覆「確認建立」，我才會送出；要放棄請回覆「取消」。（10 分鐘內有效）"""
                .formatted(email, category, description), ChatStatus.SUCCESS, card);
    }

    private Reply confirm(String key, String email) {
        Draft draft = drafts.remove(key);
        if (draft == null || !draft.email().equalsIgnoreCase(email)) {
            logResolved(draft, ActionLogRepository.CANCELLED, "確認者與申請人帳號不符");
            return new Reply("找不到屬於你的待確認工單，請重新說明問題。", ChatStatus.VALIDATION_ERROR);
        }
        ItTicketRepository.Ticket ticket;
        try {
            ticket = tools.createItSupportTicket(true, draft.email(), draft.category(), draft.summary());
        } catch (RuntimeException exception) {
            logResolved(draft, ActionLogRepository.FAILED, "建立時發生例外");
            throw exception;
        }
        if (ticket == null) {
            logResolved(draft, ActionLogRepository.FAILED, "建立失敗");
            return new Reply("工單建立失敗，請稍後再試或直接聯絡 IT 窗口。", ChatStatus.VALIDATION_ERROR);
        }
        TicketIssueSync.Result synced = syncIssue(ticket);
        logResolved(draft, ActionLogRepository.EXECUTED, referenceOf(ticket, synced));
        return new Reply("✅ 已建立 IT 工單 %s\n・分類：%s\n・問題描述：%s\n・狀態：待處理（OPEN）%s"
                .formatted(ticket.code(), ticket.category(), ticket.summary(), syncNote(synced)), ChatStatus.SUCCESS);
    }

    /** 同步 GitHub Issue；任何狀況都不會讓已建立的工單失敗。 */
    private TicketIssueSync.Result syncIssue(ItTicketRepository.Ticket ticket) {
        if (issueSync == null) return null;
        try {
            TicketIssueSync.Result result = issueSync.sync(ticket);
            if (result != null && result.created() && ticketRepository != null) {
                ticketRepository.attachIssueUrl(ticket.id(), result.url());
            }
            return result;
        } catch (RuntimeException exception) {
            LOG.warn("工單 {} 同步 GitHub 時發生未預期的錯誤", ticket.code(), exception);
            return new TicketIssueSync.Result(false, null, "同步時發生未預期的錯誤");
        }
    }

    private static String referenceOf(ItTicketRepository.Ticket ticket, TicketIssueSync.Result synced) {
        if (synced == null) return ticket.code();
        return synced.created() ? ticket.code() + "＋GitHub Issue" : ticket.code() + "（GitHub 同步失敗）";
    }

    private static String syncNote(TicketIssueSync.Result synced) {
        if (synced == null) return "";
        return synced.created()
                ? "\n・GitHub Issue：" + synced.url()
                : "\n・GitHub 同步失敗：" + synced.failure() + "。工單已建立，不受影響，可請管理者稍後處理。";
    }

    private Long logProposed(String email, String role, String category, String description) {
        if (actionLog == null) return null;
        try {
            return actionLog.propose(email, role, ACTION_TYPE,
                    "建立 IT 工單（%s）：%s".formatted(category, description), LocalDateTime.now(clock));
        } catch (RuntimeException exception) { // 稽核寫入失敗不能讓使用者的流程壞掉，但不能悄悄吞掉
            LOG.warn("寫入操作稽核紀錄失敗", exception);
            return null;
        }
    }

    private void logResolved(Draft draft, String status, String reference) {
        if (actionLog == null || draft == null || draft.logId() == null) return;
        try {
            actionLog.resolve(draft.logId(), status, reference, LocalDateTime.now(clock));
        } catch (RuntimeException exception) {
            LOG.warn("更新操作稽核紀錄失敗", exception);
        }
    }

    private static String roleOf(Authentication authentication) {
        if (authentication == null) return "UNKNOWN";
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_MANAGER"::equals) ? "MANAGER" : "DEVELOPER";
    }
}
