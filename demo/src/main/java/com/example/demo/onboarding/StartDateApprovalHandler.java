package com.example.demo.onboarding;

import com.example.demo.ChatStatus;
import com.example.demo.actions.ActionCard;
import com.example.demo.actions.ActionLogRepository;
import com.example.demo.itsupport.ItTicketRules;
import com.example.demo.onboarding.StartDateProposalRepository.Proposal;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 主管核准新人到職日 (Step 5c)。新人第一次使用導引時，agent 先提議到職日；主管在聊天說「待核准的到職日」
 * → 出確認卡片 → 「核准到職日」才會真的更新到職日，也可以「駁回」，或說「到職日改成 2026-12-01」調整後再核准。
 * 沒有確認就什麼都不會改變；提出、核准、駁回、取消、逾時都寫進操作稽核紀錄。
 * 草稿只存在伺服器記憶體、綁定對話與主管帳號，10 分鐘過期。
 */
@Component
public class StartDateApprovalHandler {

    public record Reply(String answer, ChatStatus status, ActionCard card) {
        public Reply(String answer, ChatStatus status) {
            this(answer, status, null);
        }
    }

    private record Draft(long proposalId, String newHire, LocalDate date, String manager,
                         Instant expiresAt, Long logId) {}

    static final String ACTION_TYPE = "ONBOARDING_START_DATE";
    static final Duration DRAFT_TTL = Duration.ofMinutes(10);
    private static final Logger LOG = LoggerFactory.getLogger(StartDateApprovalHandler.class);

    private final StartDateProposalRepository proposals;
    private final OnboardingRepository onboarding;
    private final ActionLogRepository log;
    private final AuthorResolver authorResolver;
    private final Clock clock;
    private final Map<String, Draft> drafts = new ConcurrentHashMap<>();

    @Autowired
    public StartDateApprovalHandler(StartDateProposalRepository proposals, OnboardingRepository onboarding,
                                    ActionLogRepository log, AuthorResolver authorResolver) {
        this(proposals, onboarding, log, authorResolver, Clock.systemDefaultZone());
    }

    StartDateApprovalHandler(StartDateProposalRepository proposals, OnboardingRepository onboarding,
                             ActionLogRepository log, AuthorResolver authorResolver, Clock clock) {
        this.proposals = proposals;
        this.onboarding = onboarding;
        this.log = log;
        this.authorResolver = authorResolver;
        this.clock = clock;
    }

    /** 這個對話是否有尚未過期、等待核准的到職日卡片。 */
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
                roleOf(authentication));
    }

    Reply handle(String conversationId, String userQuery, String email, String role) {
        if (!"MANAGER".equals(role)) {
            return new Reply("只有主管可以核准新人到職日。新人第一次使用導引時，我會先提議到職日，再請主管核准。",
                    ChatStatus.RBAC_DENIED);
        }
        if (!StringUtils.hasText(email)) {
            return new Reply("無法辨識目前登入帳號的 email，無法核准到職日。", ChatStatus.VALIDATION_ERROR);
        }
        String key = draftKey(conversationId, email);
        boolean pending = pending(key);

        if (StartDateRules.isConfirmation(userQuery)) {
            return pending ? decide(key, email, true) : noPending();
        }
        if (StartDateRules.isRejection(userQuery)) {
            return pending ? decide(key, email, false) : noPending();
        }
        if (pending && StartDateRules.isAdjustment(userQuery)) {
            return adjust(key, email, userQuery);
        }
        if (pending && ItTicketRules.isCancellation(userQuery)) {
            logResolved(drafts.remove(key), ActionLogRepository.CANCELLED, "主管取消，提案仍待核准");
            return new Reply("已關閉卡片，到職日沒有任何變更；提案仍在待核准清單中。", ChatStatus.SUCCESS);
        }
        return propose(key, email);
    }

    private Reply noPending() {
        return new Reply("目前沒有待核准的到職日卡片（可能已過期）。請再說一次「待核准的到職日」。",
                ChatStatus.VALIDATION_ERROR);
    }

    private Reply propose(String key, String manager) {
        Proposal proposal = proposals.oldestPending().orElse(null);
        if (proposal == null) {
            return new Reply("目前沒有待核准的新人到職日。", ChatStatus.SUCCESS);
        }
        return issueCard(key, manager, proposal, proposal.proposedDate(), true);
    }

    private Reply adjust(String key, String manager, String userQuery) {
        Draft current = drafts.get(key);
        if (current == null) {
            return noPending();
        }
        LocalDate today = LocalDate.now(clock);
        LocalDate date = StartDateRules.parseAdjustment(userQuery, today).orElse(null);
        if (date == null) {
            return new Reply("看不懂這個日期。請說「到職日改成 2026-12-01」。", ChatStatus.VALIDATION_ERROR);
        }
        if (date.isBefore(today.minusDays(60)) || date.isAfter(today.plusDays(90))) {
            return new Reply("到職日需在今天前 60 天到後 90 天之間（%s ～ %s）。"
                    .formatted(today.minusDays(60), today.plusDays(90)), ChatStatus.VALIDATION_ERROR);
        }
        Proposal proposal = proposals.findById(current.proposalId()).orElse(null);
        if (proposal == null || !StartDateProposalRepository.PENDING.equals(proposal.status())) {
            drafts.remove(key);
            logResolved(current, ActionLogRepository.CANCELLED, "提案已被處理");
            return new Reply("這筆提案已經被處理過了。", ChatStatus.VALIDATION_ERROR);
        }
        return issueCard(key, manager, proposal, date, false);
    }

    private Reply issueCard(String key, String manager, Proposal proposal, LocalDate date, boolean fresh) {
        drafts.values().removeIf(old -> {
            boolean expired = !old.expiresAt().isAfter(clock.instant());
            if (expired) logResolved(old, ActionLogRepository.EXPIRED, "逾時未確認");
            return expired;
        });
        Instant expiresAt = clock.instant().plus(DRAFT_TTL);
        Long logId = logProposed(manager, proposal.email(), date);
        Draft previous = drafts.put(key, new Draft(proposal.id(), proposal.email(), date, manager, expiresAt, logId));
        logResolved(previous, ActionLogRepository.CANCELLED, "被新的草稿取代");

        String current = onboarding.findProfile(proposal.email())
                .map(profile -> profile.startDate().toString()).orElse("尚未建立");
        String basis = fresh
                ? "首次使用導引日 %s（遇週末順延到下個工作日）".formatted(proposal.proposedAt().toLocalDate())
                : "主管調整（原提議 %s）".formatted(describe(proposal.proposedDate()));
        int others = Math.max(0, proposals.countPending() - 1);
        ActionCard card = new ActionCard(ACTION_TYPE, "核准新人到職日（尚未生效）",
                List.of(new ActionCard.Field("新人", proposal.email()),
                        new ActionCard.Field("到職日", describe(date)),
                        new ActionCard.Field("目前暫用", current),
                        new ActionCard.Field("提議依據", basis)),
                expiresAt.toString(), "核准到職日", "核准到職日", "駁回", "駁回");
        return new Reply("""
                【核准新人到職日】尚未生效
                ・新人：%s
                ・到職日：%s
                ・目前暫用：%s（新人第一次使用導引的日期）
                ・提議依據：%s
                %s
                核准請回覆「核准到職日」；不同意請回覆「駁回」；要改日期請說「到職日改成 2026-12-01」；
                先放著請回覆「取消」。（10 分鐘內有效）"""
                .formatted(proposal.email(), describe(date), current, basis,
                        others > 0 ? "・另有 %d 筆待核准，處理完這筆再說一次「待核准的到職日」。".formatted(others) : ""),
                ChatStatus.SUCCESS, card);
    }

    private Reply decide(String key, String manager, boolean approve) {
        Draft draft = drafts.remove(key);
        if (draft == null || !draft.manager().equalsIgnoreCase(manager)) {
            logResolved(draft, ActionLogRepository.CANCELLED, "確認者與提出者帳號不符");
            return new Reply("找不到屬於你的待核准卡片，請重新提出。", ChatStatus.VALIDATION_ERROR);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        try {
            boolean decided = proposals.decide(draft.proposalId(),
                    approve ? StartDateProposalRepository.APPROVED : StartDateProposalRepository.REJECTED,
                    manager, approve ? draft.date() : null, now);
            if (!decided) {
                logResolved(draft, ActionLogRepository.CANCELLED, "提案已被處理");
                return new Reply("這筆提案已經被處理過了。", ChatStatus.VALIDATION_ERROR);
            }
            if (approve) {
                onboarding.createProfileIfAbsent(draft.newHire(), draft.date(), null);
                onboarding.updateStartDate(draft.newHire(), draft.date());
            }
        } catch (RuntimeException exception) {
            logResolved(draft, ActionLogRepository.FAILED, "核准失敗");
            throw exception;
        }
        logResolved(draft, ActionLogRepository.EXECUTED, approve ? "核准 " + draft.date() : "已駁回");
        return approve
                ? new Reply("✅ 已核准 %s 的到職日：%s。導引天數會從這天起算。"
                        .formatted(draft.newHire(), describe(draft.date())), ChatStatus.SUCCESS)
                : new Reply("已駁回 %s 的到職日提議，目前仍暫用新人第一次使用導引的日期。"
                        .formatted(draft.newHire()), ChatStatus.SUCCESS);
    }

    private static String describe(LocalDate date) {
        return "%s（%s）".formatted(date, date.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.TAIWAN));
    }

    private static String roleOf(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return "UNKNOWN";
        }
        return authentication.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_MANAGER"::equals) ? "MANAGER" : "DEVELOPER";
    }

    private Long logProposed(String manager, String newHire, LocalDate date) {
        try {
            return log.propose(manager, "MANAGER", ACTION_TYPE,
                    "核准 %s 到職日 %s".formatted(newHire, date), LocalDateTime.now(clock));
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
