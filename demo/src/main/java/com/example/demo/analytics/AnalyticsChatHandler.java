package com.example.demo.analytics;

import com.example.demo.ChatStatus;
import com.example.demo.analytics.StagnationService.Item;
import com.example.demo.analytics.StagnationService.Reason;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 聊天視窗的停滯任務分析 (Step 4a)：事實全由 SQL 規則計算並由程式排版，不呼叫 LLM。 */
@Component
public class AnalyticsChatHandler {

    static final int MAX_LISTED = 10;

    public record Reply(String answer, ChatStatus status) {}

    private final StagnationService stagnationService;
    private final DailyReportSqlRepository repository;
    private final AuthorResolver authorResolver;

    public AnalyticsChatHandler(
            StagnationService stagnationService, DailyReportSqlRepository repository, AuthorResolver authorResolver) {
        this.stagnationService = stagnationService;
        this.repository = repository;
        this.authorResolver = authorResolver;
    }

    public Reply handle(String userQuery, String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(userQuery, role, authorResolver.resolve(authentication).orElse(null));
    }

    Reply handle(String userQuery, String role, String requesterAuthor) {
        String requested = detectAuthor(userQuery, repository.findAuthors()).orElse(null);
        StagnationService.Report report;
        try {
            report = stagnationService.detect(role, requesterAuthor, requested, null);
        } catch (AccessDeniedException exception) {
            return new Reply("在您的權限範圍內無法提供這份分析：" + exception.getMessage(), ChatStatus.RBAC_DENIED);
        }
        return new Reply(format(report), ChatStatus.SUCCESS);
    }

    public static Optional<String> detectAuthor(String userQuery, List<String> authors) {
        if (!StringUtils.hasText(userQuery) || authors == null) {
            return Optional.empty();
        }
        return authors.stream().filter(StringUtils::hasText).filter(userQuery::contains)
                .max(Comparator.comparingInt(String::length));
    }

    static String format(StagnationService.Report report) {
        if (report.asOf() == null) {
            return "目前沒有可分析的日報資料。";
        }
        String criteria = "判斷條件：近 %d 天內同一任務至少回報 %d 次、跨度 ≥ %d 天，進度增加不到 %d 個百分點；或最近連續兩次回報都卡關。"
                .formatted(StagnationService.WINDOW_DAYS, StagnationService.MIN_APPEARANCES,
                        StagnationService.MIN_SPAN_DAYS, StagnationService.MIN_PROGRESS_GAIN);
        if (report.items().isEmpty()) {
            return "【停滯任務偵測】%s ～ %s（檢查 %d 位同仁）\n沒有發現停滯的任務。\n%s".formatted(
                    report.from(), report.asOf(), report.authorsChecked(), criteria);
        }
        StringBuilder text = new StringBuilder("【停滯任務偵測】%s ～ %s（檢查 %d 位同仁），共 %d 項需要關注："
                .formatted(report.from(), report.asOf(), report.authorsChecked(), report.items().size()));
        int index = 1;
        for (Item item : report.items().stream().limit(MAX_LISTED).toList()) {
            text.append("\n%d. %s｜%s：%d%% → %d%%，%d 次回報，已停滯約 %d 天"
                    .formatted(index++, item.author(), item.taskName(), item.firstProgress(),
                            item.lastProgress(), item.appearances(), item.stagnantDays()));
            if (item.reasons().contains(Reason.BLOCKED)) {
                text.append("\n   🚧 連續卡關");
                if (StringUtils.hasText(item.blockerNote())) {
                    text.append("：").append(item.blockerNote());
                }
            }
        }
        if (report.items().size() > MAX_LISTED) {
            text.append("\n…另有 %d 項。".formatted(report.items().size() - MAX_LISTED));
        }
        return text.append("\n\n").append(criteria).toString();
    }
}
