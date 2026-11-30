package com.example.demo.analytics;

import com.example.demo.ChatStatus;
import com.example.demo.analytics.PerformanceService.Series;
import com.example.demo.analytics.PerformanceService.WeekPoint;
import com.example.demo.report.AuthorResolver;
import com.example.demo.report.DailyReportSqlRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** 聊天視窗的每週進度與績效指標 (Step 4b)：數字全由 SQL 計算並由程式排版，不呼叫 LLM。 */
@Component
public class PerformanceChatHandler {

    public record Reply(String answer, ChatStatus status) {}

    private final PerformanceService performanceService;
    private final DailyReportSqlRepository repository;
    private final AuthorResolver authorResolver;

    public PerformanceChatHandler(
            PerformanceService performanceService, DailyReportSqlRepository repository, AuthorResolver authorResolver) {
        this.performanceService = performanceService;
        this.repository = repository;
        this.authorResolver = authorResolver;
    }

    public Reply handle(String userQuery, String role) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return handle(userQuery, role, authorResolver.resolve(authentication).orElse(null));
    }

    Reply handle(String userQuery, String role, String requesterAuthor) {
        String requested = AnalyticsChatHandler.detectAuthor(userQuery, repository.findAuthors()).orElse(null);
        try {
            return new Reply(format(performanceService.weekly(role, requesterAuthor, requested, null, null)),
                    ChatStatus.SUCCESS);
        } catch (AccessDeniedException exception) {
            return new Reply("在您的權限範圍內無法提供這份分析：" + exception.getMessage(), ChatStatus.RBAC_DENIED);
        }
    }

    static String format(PerformanceService.Trend trend) {
        if (trend.asOf() == null || trend.weekStarts().isEmpty()) {
            return "目前沒有可分析的日報資料。";
        }
        int last = trend.weekStarts().size() - 1;
        StringBuilder text = new StringBuilder("【每週進度與績效】截至 %s，本週為 %s ～ %s（週一～週日）"
                .formatted(trend.asOf(), trend.weekStarts().get(last), trend.weekStarts().get(last).plusDays(6)));
        List<Series> rows = new ArrayList<>(trend.series());
        if (trend.team() != null) {
            rows.add(0, trend.team());
        }
        for (Series series : rows) {
            WeekPoint current = series.weeks().get(last);
            WeekPoint previous = last > 0 ? series.weeks().get(last - 1) : null;
            text.append("\n・").append(series.author()).append("：");
            if (current.taskCount() == 0) {
                text.append("本週沒有日報");
                continue;
            }
            text.append("日報 %d 份、任務 %d 項、完成 %d 項（%s%%）、卡關 %d 項、平均進度 %s%%"
                    .formatted(current.reportCount(), current.taskCount(), current.doneCount(),
                            number(current.completionPercent()), current.blockedCount(),
                            number(current.avgProgress())));
            if (previous != null && previous.avgProgress() != null && current.avgProgress() != null) {
                double delta = Math.round((current.avgProgress() - previous.avgProgress()) * 10) / 10.0;
                text.append("（較上週 %s）".formatted(delta == 0 ? "持平" : (delta > 0 ? "+" : "") + number(delta)));
            }
            if (current.weightedAvgProgress() != null) {
                text.append("；加權回報量 %s、加權平均進度 %s%%"
                        .formatted(number(current.weightedVolume()), number(current.weightedAvgProgress())));
            }
        }
        return text.append("\n\n指標說明：以該週日報裡回報的任務項計算（重複回報同一任務會各算一次，代表回報量而非產出量）。")
                .append("每週折線圖請看畫面上方的「進度趨勢」面板。")
                .append(weightNote(trend.weights())).toString();
    }

    /** 加權回報量的算法與目前係數 (係數由團隊決定，可用設定檔調整)；明確說明它不是績效評分。 */
    static String weightNote(MetricWeights weights) {
        if (weights == null) {
            return "";
        }
        return "\n加權回報量：每項回報的任務依優先度加權（高 %s／中 %s／低 %s），卡關且未完成的任務再乘 %s，加總而得；"
                .formatted(number(weights.high()), number(weights.medium()), number(weights.low()),
                        number(weights.blockedFactor()))
                + "係數是暫定值、可調整，用來反映回報內容的份量，不是績效評分。";
    }

    private static String number(Double value) {
        if (value == null) {
            return "-";
        }
        return value == Math.rint(value) ? String.valueOf(value.longValue()) : String.valueOf(value);
    }
}
