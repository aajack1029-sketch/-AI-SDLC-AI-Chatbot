package com.example.demo.analytics;

import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.DailyReportSqlRepository.TaskRow;
import com.example.demo.report.HandoverService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 每週進度趨勢與績效指標 (Step 4b)。全部由 SQL 資料依固定定義計算，不經過 LLM。
 *
 * <p>指標定義 (以「該週內的日報」為單位，週一～週日)：
 * 日報數＝該週提交的日報份數；任務數＝這些日報裡回報的任務項數；完成數＝進度 100% 的任務項數；
 * 卡關數＝標記卡關且未完成的任務項數；平均進度＝這些任務項進度的平均。
 * 同一任務跨日報重複回報會各算一次，所以這是「回報量」指標，不是「產出量」。
 *
 * <p>Step 5d 加上「加權回報量」(每項任務依優先度與卡關狀態乘上難度係數後加總) 與「加權平均進度」
 * (以同一組係數加權的平均進度)；係數見 {@link MetricWeights}，可用 {@code app.metrics.weight.*} 調整。
 * 它仍然是回報量，不是績效評分。
 */
@Service
public class PerformanceService {

    public static final int DEFAULT_WEEKS = 8;
    public static final int MAX_WEEKS = 26;

    /**
     * @param weightedVolume      該週所有回報任務的加權總和 (無任務時為 0)
     * @param weightedAvgProgress 以同一組係數加權的平均進度 (無任務時為 null)
     */
    public record WeekPoint(
            LocalDate weekStart, int reportCount, int taskCount, int doneCount, int blockedCount,
            Double avgProgress, Double completionPercent, double weightedVolume, Double weightedAvgProgress) {

        /** 不含加權指標 (加權回報量 0、加權平均進度空值)。 */
        public WeekPoint(LocalDate weekStart, int reportCount, int taskCount, int doneCount, int blockedCount,
                         Double avgProgress, Double completionPercent) {
            this(weekStart, reportCount, taskCount, doneCount, blockedCount, avgProgress, completionPercent,
                    0.0, null);
        }
    }

    public record Series(String author, List<WeekPoint> weeks) {}

    /** @param team 主管查多位同仁時的整體彙總；員工或指定單一同仁時為 null */
    public record Trend(
            LocalDate asOf, LocalDate from, List<LocalDate> weekStarts, List<Series> series, Series team,
            MetricWeights weights) {

        public Trend(LocalDate asOf, LocalDate from, List<LocalDate> weekStarts, List<Series> series, Series team) {
            this(asOf, from, weekStarts, series, team, MetricWeights.DEFAULT);
        }
    }

    private final DailyReportSqlRepository repository;
    private MetricWeights weights = MetricWeights.DEFAULT;

    public PerformanceService(DailyReportSqlRepository repository) {
        this.repository = repository;
    }

    /** 難度係數 (Step 5d)；超出 0.1～5 的值會被限制在範圍內。 */
    @Autowired
    public void configureWeights(
            @Value("${app.metrics.weight.high:1.5}") double high,
            @Value("${app.metrics.weight.medium:1.0}") double medium,
            @Value("${app.metrics.weight.low:0.7}") double low,
            @Value("${app.metrics.weight.blocked-factor:1.2}") double blockedFactor) {
        this.weights = new MetricWeights(high, medium, low, blockedFactor);
    }

    public MetricWeights weights() {
        return weights;
    }

    /**
     * @param requesterRole   DEVELOPER 或 MANAGER (來自已驗證的登入角色)
     * @param requesterAuthor 登入帳號對應的作者姓名，沒有對應時為 null
     * @param requestedAuthor 員工只能查自己；主管留空代表全部同仁
     * @param weeks           最近幾週 (含基準日所在週)，預設 8，最多 26
     */
    public Trend weekly(
            String requesterRole, String requesterAuthor, String requestedAuthor, Integer weeks, LocalDate asOf) {
        int weekCount = weeks == null ? DEFAULT_WEEKS : weeks;
        if (weekCount < 1 || weekCount > MAX_WEEKS) {
            throw new IllegalArgumentException("weeks 必須介於 1 到 %d。".formatted(MAX_WEEKS));
        }
        List<String> roles = HandoverService.accessibleRoles(requesterRole);
        boolean manager = "MANAGER".equalsIgnoreCase(requesterRole);
        List<String> authors = selectAuthors(manager, requesterAuthor, requestedAuthor);

        LocalDate end = asOf;
        if (end == null) {
            for (String author : authors) {
                LocalDate latest = repository.latestReportDate(author, roles).orElse(null);
                if (latest != null && (end == null || latest.isAfter(end))) {
                    end = latest;
                }
            }
        }
        if (end == null) {
            return new Trend(null, null, List.of(), List.of(), null, weights);
        }
        LocalDate lastWeek = monday(end);
        LocalDate firstWeek = lastWeek.minusWeeks(weekCount - 1L);
        List<LocalDate> weekStarts = new ArrayList<>();
        for (LocalDate week = firstWeek; !week.isAfter(lastWeek); week = week.plusWeeks(1)) {
            weekStarts.add(week);
        }

        List<Series> series = new ArrayList<>();
        Map<LocalDate, Acc> teamAcc = new LinkedHashMap<>();
        weekStarts.forEach(week -> teamAcc.put(week, new Acc()));
        for (String author : authors) {
            List<TaskRow> rows = repository.findTaskRows(author, firstWeek, lastWeek.plusDays(6), roles);
            Map<LocalDate, Acc> perWeek = accumulate(rows, weekStarts, weights);
            perWeek.forEach((week, acc) -> teamAcc.get(week).add(acc));
            series.add(new Series(author, points(perWeek)));
        }
        Series team = manager && authors.size() > 1 ? new Series("全部同仁", points(teamAcc)) : null;
        return new Trend(end, firstWeek, List.copyOf(weekStarts), List.copyOf(series), team, weights);
    }

    private List<String> selectAuthors(boolean manager, String requesterAuthor, String requestedAuthor) {
        if (manager) {
            return StringUtils.hasText(requestedAuthor) ? List.of(requestedAuthor.trim()) : repository.findAuthors();
        }
        if (!StringUtils.hasText(requesterAuthor)) {
            throw new AccessDeniedException("此登入帳號尚未對應到日報作者，無法查詢進度趨勢。");
        }
        if (StringUtils.hasText(requestedAuthor) && !requestedAuthor.trim().equals(requesterAuthor)) {
            throw new AccessDeniedException("員工只能查詢自己的進度趨勢。");
        }
        return List.of(requesterAuthor);
    }

    static LocalDate monday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    static Map<LocalDate, Acc> accumulate(List<TaskRow> rows, List<LocalDate> weekStarts) {
        return accumulate(rows, weekStarts, MetricWeights.DEFAULT);
    }

    /** @param rows 同一位作者在視窗內的任務列 */
    static Map<LocalDate, Acc> accumulate(List<TaskRow> rows, List<LocalDate> weekStarts, MetricWeights weights) {
        Map<LocalDate, Acc> perWeek = new LinkedHashMap<>();
        weekStarts.forEach(week -> perWeek.put(week, new Acc()));
        for (TaskRow row : rows) {
            Acc acc = perWeek.get(monday(row.reportDate()));
            if (acc == null) {
                continue;
            }
            acc.reports.add(row.reportId());
            acc.tasks++;
            acc.progressSum += row.progressPercent();
            boolean openAndBlocked = row.progressPercent() < 100 && row.blocked();
            double weight = weights.weightOf(row.priority(), openAndBlocked);
            acc.weighted += weight;
            acc.weightedProgress += weight * row.progressPercent();
            if (row.progressPercent() >= 100) {
                acc.done++;
            } else if (row.blocked()) {
                acc.blocked++;
            }
        }
        return perWeek;
    }

    private static List<WeekPoint> points(Map<LocalDate, Acc> perWeek) {
        List<WeekPoint> points = new ArrayList<>();
        perWeek.forEach((week, acc) -> points.add(new WeekPoint(
                week, acc.reports.size(), acc.tasks, acc.done, acc.blocked,
                acc.tasks == 0 ? null : round1((double) acc.progressSum / acc.tasks),
                acc.tasks == 0 ? null : round1(100.0 * acc.done / acc.tasks),
                round1(acc.weighted),
                acc.tasks == 0 || acc.weighted == 0 ? null : round1(acc.weightedProgress / acc.weighted))));
        return points;
    }

    private static double round1(double value) {
        return Math.round(value * 10) / 10.0;
    }

    static final class Acc {
        final Set<String> reports = new HashSet<>();
        int tasks;
        int done;
        int blocked;
        long progressSum;
        double weighted;
        double weightedProgress;

        void add(Acc other) {
            reports.addAll(other.reports);
            tasks += other.tasks;
            done += other.done;
            blocked += other.blocked;
            progressSum += other.progressSum;
            weighted += other.weighted;
            weightedProgress += other.weightedProgress;
        }
    }
}
