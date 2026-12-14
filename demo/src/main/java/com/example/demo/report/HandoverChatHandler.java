package com.example.demo.report;

import com.example.demo.PromptLibrary;
import com.example.demo.RequestMetrics;
import com.example.demo.ChatStatus;
import com.example.demo.report.HandoverSummary.HandoverTask;
import com.example.demo.report.HandoverSummary.TaskStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 聊天視窗的「交接摘要」處理 (Step 2c)。
 *
 * <p>數字與任務清單全部由 SQL 計算並由程式排版，Gemini 只負責補上「交接建議」，
 * 不會經手任何統計數字。權限沿用 {@link HandoverService}：員工只能查自己，主管可查任何人。
 */
@Slf4j
@Component
public class HandoverChatHandler {

    static final int MAX_LISTED_TASKS = 10;

    private static final Pattern PROJECT_ID_PATTERN =
            Pattern.compile("\\b[A-Z][A-Z0-9]*(?:-[A-Z0-9]+)+\\b", Pattern.CASE_INSENSITIVE);
    private static final String ADVICE_PROMPT = PromptLibrary.load("handover-advice");

    public record Reply(
            String answer, ChatStatus status, List<DelegatedHandoverSummary.ProgressPoint> progressTrend) {
        public Reply {
            progressTrend = progressTrend == null ? List.of() : List.copyOf(progressTrend);
        }

        public Reply(String answer, ChatStatus status) {
            this(answer, status, List.of());
        }
    }

    private final HandoverService handoverService;
    private final DailyReportSqlRepository repository;
    private final AuthorResolver authorResolver;
    private final Function<String, String> adviceGenerator;

    @Autowired
    public HandoverChatHandler(
            HandoverService handoverService,
            DailyReportSqlRepository repository,
            AuthorResolver authorResolver,
            ChatClient.Builder chatClientBuilder) {
        this(handoverService, repository, authorResolver, adviceGeneratorOf(chatClientBuilder.build()));
    }

    HandoverChatHandler(
            HandoverService handoverService,
            DailyReportSqlRepository repository,
            AuthorResolver authorResolver,
            Function<String, String> adviceGenerator) {
        this.handoverService = handoverService;
        this.repository = repository;
        this.authorResolver = authorResolver;
        this.adviceGenerator = adviceGenerator;
    }

    private static Function<String, String> adviceGeneratorOf(ChatClient client) {
        return summaryText -> {
            RequestMetrics.count("gemini.advice");
            return RequestMetrics.time("llm_answer", () -> com.example.demo.ModelText.join(client.prompt()
                    .system(ADVICE_PROMPT)
                    .user(summaryText)
                    .call()
                    .chatResponse()));
        };
    }

    /** 以目前請求的登入身分 (Firebase JWT) 對應作者，再產生交接摘要。 */
    public Reply handle(String userQuery, String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(userQuery, role, authorResolver.resolve(authentication).orElse(null),
                authorResolver.resolveUid(authentication).orElse(null));
    }

    Reply handle(String userQuery, String role, String requesterAuthor) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(userQuery, role, requesterAuthor, authorResolver.resolveUid(authentication).orElse(null));
    }

    Reply handle(String userQuery, String role, String requesterAuthor, String delegateUid) {
        String requestedAuthor = detectAuthor(userQuery, repository.findAuthors()).orElse(null);

        HandoverView summary;
        try {
            boolean delegatedRequest = !"MANAGER".equalsIgnoreCase(role)
                    && StringUtils.hasText(requestedAuthor)
                    && (!StringUtils.hasText(requesterAuthor)
                        || !requestedAuthor.trim().equals(requesterAuthor.trim()));
            summary = delegatedRequest
                    ? handoverService.summarizeForRequester(role, delegateUid,
                            authorResolver.resolveEmail(
                                    SecurityContextHolder.getContext().getAuthentication()).orElse(null),
                            requesterAuthor, requestedAuthor, null, null,
                            HandoverService.SortBy.PRIORITY, userQuery, detectProjectId(userQuery).orElse(null))
                    : handoverService.summarize(
                            role, requesterAuthor, requestedAuthor, null, null, HandoverService.SortBy.PRIORITY);
        } catch (AccessDeniedException exception) {
            return new Reply("在您的權限範圍內無法提供這份交接摘要：" + exception.getMessage(),
                    ChatStatus.RBAC_DENIED);
        } catch (IllegalArgumentException exception) {
            return new Reply("請在問題中指出要整理哪一位同仁的交接，例如：「幫我整理林小華的交接」。",
                    ChatStatus.VALIDATION_ERROR);
        }

        String facts;
        boolean noTasks;
        if (summary instanceof DelegatedHandoverSummary delegated) {
            facts = format(delegated);
            noTasks = delegated.tasks().isEmpty();
        } else {
            HandoverSummary ownOrManager = (HandoverSummary) summary;
            facts = format(ownOrManager);
            noTasks = ownOrManager.totalTasks() == 0;
        }
        if (noTasks) {
            return new Reply(facts, ChatStatus.SUCCESS, progressTrendOf(summary));
        }

        String advice = null;
        try {
            advice = adviceGenerator.apply(facts);
        } catch (RuntimeException exception) {
            log.warn("交接建議產生失敗，只回傳 SQL 統計結果：{}", exception.getMessage());
        }
        String answer = StringUtils.hasText(advice)
                ? facts + "\n\n💡 交接建議\n" + advice.trim()
                : facts;
        return new Reply(answer, ChatStatus.SUCCESS, progressTrendOf(summary));
    }

    private static List<DelegatedHandoverSummary.ProgressPoint> progressTrendOf(HandoverView summary) {
        return summary instanceof DelegatedHandoverSummary delegated
                ? delegated.progressTrend()
                : List.of();
    }

    /** 問題中出現的作者姓名 (取最長的比對)；沒有提到任何人時回傳空值，代表查自己。 */
    static Optional<String> detectAuthor(String userQuery, List<String> authors) {
        if (!StringUtils.hasText(userQuery) || authors == null) {
            return Optional.empty();
        }
        return authors.stream()
                .filter(StringUtils::hasText)
                .filter(userQuery::contains)
                .max(Comparator.comparingInt(String::length));
    }

    static Optional<String> detectProjectId(String userQuery) {
        if (!StringUtils.hasText(userQuery)) {
            return Optional.empty();
        }
        Matcher matcher = PROJECT_ID_PATTERN.matcher(userQuery);
        return matcher.find() ? Optional.of(matcher.group().toUpperCase(java.util.Locale.ROOT))
                : Optional.empty();
    }

    static String format(HandoverSummary summary) {
        if (summary.from() == null || summary.to() == null) {
            return "%s 目前沒有可查詢的日報任務。".formatted(summary.author());
        }
        if (summary.totalTasks() == 0) {
            return "%s 在 %s ～ %s 沒有可顯示的任務。".formatted(
                    summary.author(), summary.from(), summary.to());
        }

        StringBuilder text = new StringBuilder();
        text.append("【%s 的交接摘要】%s ～ %s\n".formatted(
                summary.author(), summary.from(), summary.to()));
        text.append("共 %d 項任務：已完成 %d、進行中 %d、卡關 %d、未開始 %d".formatted(
                summary.totalTasks(),
                count(summary, TaskStatus.DONE),
                count(summary, TaskStatus.IN_PROGRESS),
                count(summary, TaskStatus.BLOCKED),
                count(summary, TaskStatus.NOT_STARTED)));
        if (summary.duplicatesRemoved() > 0) {
            text.append("（原始 %d 筆，已合併 %d 筆重複）".formatted(
                    summary.rawTaskCount(), summary.duplicatesRemoved()));
        }

        List<HandoverTask> open = summary.tasks().stream()
                .filter(task -> task.status() != TaskStatus.DONE).toList();
        List<HandoverTask> done = summary.tasks().stream()
                .filter(task -> task.status() == TaskStatus.DONE).toList();

        if (open.isEmpty()) {
            text.append("\n\n沒有未完成的任務。");
        } else {
            text.append("\n\n待交接任務（共 %d 項，依優先度排序）：".formatted(open.size()));
            for (int index = 0; index < Math.min(open.size(), MAX_LISTED_TASKS); index++) {
                HandoverTask task = open.get(index);
                text.append("\n%d. [%s] %s — %s %d%%".formatted(
                        index + 1, priorityLabel(task), task.taskName(),
                        statusLabel(task.status()), task.progressPercent()));
                if (StringUtils.hasText(task.blockerNote())) {
                    text.append("，卡關原因：").append(task.blockerNote());
                }
                text.append("（最後更新 %s）".formatted(task.lastReportDate()));
            }
            if (open.size() > MAX_LISTED_TASKS) {
                text.append("\n…另有 %d 項未列出，完整清單請見上方「交接摘要」面板。"
                        .formatted(open.size() - MAX_LISTED_TASKS));
            }
        }

        if (!done.isEmpty()) {
            text.append("\n\n已完成：").append(done.stream()
                    .limit(MAX_LISTED_TASKS)
                    .map(HandoverTask::taskName)
                    .collect(Collectors.joining("、")));
            if (done.size() > MAX_LISTED_TASKS) {
                text.append(" 等 %d 項".formatted(done.size()));
            }
        }
        return text.toString();
    }

    private static String format(DelegatedHandoverSummary summary) {
        if (summary.tasks().isEmpty()) {
            return "在您的代理授權範圍內未找到相關紀錄。";
        }
        StringBuilder text = new StringBuilder("【代理交接任務】");
        for (DelegatedHandoverSummary.DelegatedTask task : summary.tasks()) {
            text.append("\n- 專案 ").append(task.projectId())
                    .append("：").append(task.taskName())
                    .append("，進度 ").append(task.progressPercent()).append("%")
                    .append("，優先度 ").append(task.priority());
            if (StringUtils.hasText(task.blocker())) {
                text.append("，卡關：").append(task.blocker());
            }
        }
        return text.toString();
    }

    private static int count(HandoverSummary summary, TaskStatus status) {
        return summary.statusCounts().getOrDefault(status, 0);
    }

    private static String priorityLabel(HandoverTask task) {
        return switch (task.priority()) {
            case HIGH -> "高";
            case MEDIUM -> "中";
            case LOW -> "低";
        };
    }

    private static String statusLabel(TaskStatus status) {
        return switch (status) {
            case DONE -> "已完成";
            case IN_PROGRESS -> "進行中";
            case BLOCKED -> "卡關";
            case NOT_STARTED -> "未開始";
        };
    }
}
