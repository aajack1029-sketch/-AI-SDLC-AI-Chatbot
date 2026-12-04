package com.example.demo.tools;

import com.example.demo.ChatStatus;
import com.example.demo.actions.ActionCard;
import com.example.demo.actions.ActionLogRepository;
import com.example.demo.itsupport.ItTicketRules;
import com.example.demo.report.AuthorResolver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.regex.Pattern;

/**
 * 交接 GitHub Issue 的確認流程 (Step 5g)。
 * 以前由 LLM 自己決定要不要呼叫建立工具，確認只靠提示詞；現在 LLM 只能「提出草稿」，
 * 實際建立要等登入者在確認卡片按下確認，由這裡檢查角色、建立 Issue，並寫進操作紀錄。
 * 草稿只存在伺服器記憶體、綁定登入帳號，10 分鐘過期。
 */
@Component
public class HandoverIssueHandler implements SdLcActionTools.HandoverProposals {

    public record Reply(String answer, ChatStatus status) {}

    private record Draft(String originalOwner, String assignee, String summary, Instant expiresAt,
                         Long logId, boolean cardShown) {
        Draft withCardShown() {
            return new Draft(originalOwner, assignee, summary, expiresAt, logId, true);
        }
    }

    public static final String ACTION_TYPE = "HANDOVER_ISSUE";
    static final String CONFIRM_TEXT = "確認建立交接 Issue";
    static final String CANCEL_TEXT = "取消建立交接 Issue";
    static final Duration DRAFT_TTL = Duration.ofMinutes(10);
    private static final Pattern GITHUB_LOGIN = Pattern.compile("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})$");
    private static final int MIN_SUMMARY = 4;
    private static final int MAX_SUMMARY = 200;
    private static final int MAX_OWNER = 50;
    private static final Logger LOG = LoggerFactory.getLogger(HandoverIssueHandler.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SdLcActionTools tools;
    private final AuthorResolver authorResolver;
    private final Clock clock;
    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();
    private ActionLogRepository actionLog;

    @Autowired
    public HandoverIssueHandler(SdLcActionTools tools, AuthorResolver authorResolver) {
        this(tools, authorResolver, Clock.systemDefaultZone());
    }

    HandoverIssueHandler(SdLcActionTools tools, AuthorResolver authorResolver, Clock clock) {
        this.tools = tools;
        this.authorResolver = authorResolver;
        this.clock = clock;
        tools.setProposals(this);
    }

    @Autowired(required = false)
    public void setActionLog(ActionLogRepository actionLog) {
        this.actionLog = actionLog;
    }

    // ---- LLM 提出草稿 (不會建立 Issue) ----

    @Override
    public String propose(String originalOwner, String assignee, String taskSummary) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        String role = roleOf(authentication);
        if (!StringUtils.hasText(email) || role == null) {
            return result("not_created", "只有員工或主管可以建立交接 Issue。");
        }
        String owner = originalOwner == null ? "" : originalOwner.trim();
        String login = assignee == null ? "" : assignee.trim();
        String summary = taskSummary == null ? "" : taskSummary.trim();
        if (owner.isEmpty() || owner.length() > MAX_OWNER) {
            return result("not_created", "請提供原負責人姓名（%d 字內）。".formatted(MAX_OWNER));
        }
        if (!GITHUB_LOGIN.matcher(login).matches()) {
            return result("not_created", "接手人的 GitHub 使用者名稱格式不正確，請向使用者確認。");
        }
        if (summary.length() < MIN_SUMMARY || summary.length() > MAX_SUMMARY) {
            return result("not_created", "交接內容需介於 %d 到 %d 字。".formatted(MIN_SUMMARY, MAX_SUMMARY));
        }
        Instant expiresAt = clock.instant().plus(DRAFT_TTL);
        Long logId = logProposed(email, role, owner, login, summary);
        Draft previous = drafts.put(email.toLowerCase(Locale.ROOT),
                new Draft(owner, login, summary, expiresAt, logId, false));
        logResolved(previous, ActionLogRepository.CANCELLED, "被新的草稿取代");
        return result("draft_created",
                "草稿已建立，尚未建立 Issue。請告訴使用者：畫面上有確認卡片，按「確認建立交接 Issue」才會建立。"
                        + "你不可以宣稱已經建立。");
    }

    /** 這一輪對話剛產生的草稿卡片 (只回傳一次)；沒有新草稿時回傳 null。 */
    public ActionCard consumeNewCard() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        if (!StringUtils.hasText(email)) {
            return null;
        }
        String key = email.toLowerCase(Locale.ROOT);
        Draft draft = drafts.get(key);
        if (draft == null || draft.cardShown() || !draft.expiresAt().isAfter(clock.instant())) {
            return null;
        }
        drafts.put(key, draft.withCardShown());
        return new ActionCard(ACTION_TYPE, "建立 GitHub 交接 Issue（尚未送出）",
                List.of(new ActionCard.Field("原負責人", draft.originalOwner()),
                        new ActionCard.Field("接手人（GitHub）", "@" + draft.assignee()),
                        new ActionCard.Field("交接內容", draft.summary())),
                draft.expiresAt().toString(), "確認建立", CONFIRM_TEXT, "取消", CANCEL_TEXT);
    }

    // ---- 使用者確認／取消 ----

    public boolean hasPendingDraft() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        if (!StringUtils.hasText(email)) {
            return false;
        }
        String key = email.toLowerCase(Locale.ROOT);
        Draft draft = drafts.get(key);
        if (draft != null && !draft.expiresAt().isAfter(clock.instant())) {
            drafts.remove(key);
            logResolved(draft, ActionLogRepository.EXPIRED, "逾時未確認");
            return false;
        }
        return draft != null;
    }

    /** 這一句是不是在確認或取消交接 Issue 草稿。卡片按鈕送出的是專屬文字，不會和其他流程混淆。 */
    public boolean isTurn(String userQuery, boolean itDraftPending) {
        if (!hasPendingDraft()) {
            return false;
        }
        String text = userQuery == null ? "" : userQuery.trim();
        if (CONFIRM_TEXT.equalsIgnoreCase(text) || CANCEL_TEXT.equalsIgnoreCase(text)) {
            return true;
        }
        return !itDraftPending
                && (ItTicketRules.isConfirmation(text) || ItTicketRules.isCancellation(text));
    }

    public Reply handle(String userQuery) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String email = authorResolver.resolveEmail(authentication).orElse(null);
        String role = roleOf(authentication);
        if (!StringUtils.hasText(email) || role == null) {
            return new Reply("只有員工或主管可以建立交接 Issue。", ChatStatus.RBAC_DENIED);
        }
        String key = email.toLowerCase(Locale.ROOT);
        String text = userQuery == null ? "" : userQuery.trim();
        boolean cancel = CANCEL_TEXT.equalsIgnoreCase(text) || ItTicketRules.isCancellation(text);
        Draft draft = drafts.remove(key);
        if (draft == null || !draft.expiresAt().isAfter(clock.instant())) {
            logResolved(draft, ActionLogRepository.EXPIRED, "逾時未確認");
            return new Reply("目前沒有待確認的交接 Issue（草稿可能已過期）。需要的話請重新說明。",
                    ChatStatus.VALIDATION_ERROR);
        }
        if (cancel) {
            logResolved(draft, ActionLogRepository.CANCELLED, "使用者取消");
            return new Reply("已取消，沒有建立任何交接 Issue。", ChatStatus.SUCCESS);
        }
        String raw;
        try {
            raw = tools.createHandoverTicket(true, draft.originalOwner(), draft.assignee(), draft.summary());
        } catch (RuntimeException exception) {
            LOG.warn("建立交接 Issue 時發生例外", exception);
            logResolved(draft, ActionLogRepository.FAILED, "建立時發生例外");
            return new Reply("交接 Issue 建立失敗，請稍後再試。", ChatStatus.ERROR);
        }
        JsonNode node = parse(raw);
        if ("created".equals(node.path("status").asText())) {
            logResolved(draft, ActionLogRepository.EXECUTED, "Issue #" + node.path("issueNumber").asText());
            return new Reply("✅ 已建立交接 GitHub Issue\n・原負責人：%s\n・接手人：@%s\n・內容：%s\n・連結：%s"
                    .formatted(draft.originalOwner(), draft.assignee(), draft.summary(),
                            node.path("issueUrl").asText()), ChatStatus.SUCCESS);
        }
        logResolved(draft, ActionLogRepository.FAILED, "GitHub 建立失敗");
        return new Reply("交接 Issue 建立失敗：" + node.path("message").asText("請稍後再試。"), ChatStatus.ERROR);
    }

    // ---- 工具 ----

    private static String result(String status, String message) {
        try {
            return JSON.writeValueAsString(Map.of("status", status, "message", message));
        } catch (Exception exception) {
            return "{\"status\":\"not_created\"}";
        }
    }

    private static JsonNode parse(String raw) {
        try {
            return JSON.readTree(raw == null ? "{}" : raw);
        } catch (Exception exception) {
            return JSON.createObjectNode();
        }
    }

    private Long logProposed(String email, String role, String owner, String assignee, String summary) {
        if (actionLog == null) return null;
        try {
            return actionLog.propose(email, role, ACTION_TYPE,
                    "建立交接 Issue（%s → @%s）：%s".formatted(owner, assignee, summary), LocalDateTime.now(clock));
        } catch (RuntimeException exception) {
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

    /** 只有員工與主管可以；ADMIN 或沒有角色回傳 null。 */
    private static String roleOf(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) return null;
        List<String> roles = authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
        if (roles.contains("ROLE_MANAGER")) return "MANAGER";
        return roles.contains("ROLE_DEVELOPER") ? "DEVELOPER" : null;
    }
}
