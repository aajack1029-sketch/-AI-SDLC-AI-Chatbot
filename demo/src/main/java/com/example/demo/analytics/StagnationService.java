package com.example.demo.analytics;

import com.example.demo.report.DailyReportSqlRepository;
import com.example.demo.report.DailyReportSqlRepository.TaskRow;
import com.example.demo.report.HandoverService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 停滯任務偵測 (Step 4a)。全部由 SQL 資料與規則計算，不經過 LLM。
 *
 * <p>同一件任務 (名稱相似，沿用交接摘要的比對規則、尚未完成) 在近 {@value #WINDOW_DAYS} 天內，
 * 下面三項條件 <b>符合任 N 項</b> 就視為停滯 (N 預設 {@value #DEFAULT_MIN_CONDITIONS}，可用
 * {@code app.stagnation.min-conditions} 調成 1～3)：
 * <ol>
 *   <li>A 進度幾乎沒動：至少回報 2 次，進度增加不到 {@value #MIN_PROGRESS_GAIN} 個百分點；</li>
 *   <li>B 目前卡關：最新一次回報標記卡關；</li>
 *   <li>C 拖了一陣子：至少回報 {@value #MIN_APPEARANCES} 次、跨度至少 {@value #MIN_SPAN_DAYS} 天。</li>
 * </ol>
 * 另外，最近連續兩次回報都卡關 (BLOCKED) 不論條件數量一律視為停滯。
 * 基準日預設為所選作者「最新一份日報」的日期，因此資料不是今天的也能正常分析。
 */
@Service
public class StagnationService {

    public static final int WINDOW_DAYS = 21;
    public static final int MIN_APPEARANCES = 3;
    public static final int MIN_SPAN_DAYS = 7;
    public static final int MIN_PROGRESS_GAIN = 10;

    public static final int DEFAULT_MIN_CONDITIONS = 2;

    /** NO_PROGRESS：進度幾乎沒動；BLOCKED：連續兩次卡關；CURRENTLY_BLOCKED：目前卡關 (只有最新一次)。 */
    public enum Reason { NO_PROGRESS, BLOCKED, CURRENTLY_BLOCKED }

    public record Item(
            String author, String taskName, int appearances, LocalDate firstDate, LocalDate lastDate,
            int firstProgress, int lastProgress, boolean blocked, String blockerNote,
            List<Reason> reasons, int stagnantDays) {}

    public record Report(LocalDate asOf, LocalDate from, int windowDays, int authorsChecked, List<Item> items,
                         int minConditions) {
        public Report(LocalDate asOf, LocalDate from, int windowDays, int authorsChecked, List<Item> items) {
            this(asOf, from, windowDays, authorsChecked, items, DEFAULT_MIN_CONDITIONS);
        }
    }

    private final DailyReportSqlRepository repository;
    private int minConditions = DEFAULT_MIN_CONDITIONS;

    public StagnationService(DailyReportSqlRepository repository) {
        this.repository = repository;
    }

    @Value("${app.stagnation.min-conditions:2}")
    public void setMinConditions(int minConditions) {
        this.minConditions = Math.max(1, Math.min(3, minConditions));
    }

    /**
     * @param requesterRole   DEVELOPER 或 MANAGER (來自已驗證的登入角色)
     * @param requesterAuthor 登入帳號對應的作者姓名，沒有對應時為 null
     * @param requestedAuthor 想查的作者；員工只能查自己，主管留空代表全部同仁
     */
    public Report detect(String requesterRole, String requesterAuthor, String requestedAuthor, LocalDate asOf) {
        return detect(requesterRole, requesterAuthor, requestedAuthor, asOf, null);
    }

    /**
     * @param asOf 分析的基準日 (期間的最後一天)；null 代表所選作者最新一份日報的日期
     * @param from 使用者指定的期間起日；null 代表基準日往前 {@value #WINDOW_DAYS} 天
     */
    public Report detect(String requesterRole, String requesterAuthor, String requestedAuthor,
                         LocalDate asOf, LocalDate from) {
        List<String> roles = HandoverService.accessibleRoles(requesterRole);
        List<String> authors = selectAuthors(requesterRole, requesterAuthor, requestedAuthor);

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
            return new Report(null, null, WINDOW_DAYS, authors.size(), List.of(), minConditions);
        }
        LocalDate start = from != null && !from.isAfter(end) ? from : end.minusDays(WINDOW_DAYS - 1L);
        int windowDays = (int) ChronoUnit.DAYS.between(start, end) + 1;

        List<Item> items = new ArrayList<>();
        for (String author : authors) {
            items.addAll(analyze(author, repository.findTaskRows(author, start, end, roles), end, minConditions));
        }
        items.sort(Comparator
                .comparing((Item item) -> !item.reasons().contains(Reason.BLOCKED))
                .thenComparing(Comparator.comparingInt(Item::stagnantDays).reversed())
                .thenComparing(Item::author));
        return new Report(end, start, windowDays, authors.size(), List.copyOf(items), minConditions);
    }

    private List<String> selectAuthors(String role, String requesterAuthor, String requestedAuthor) {
        boolean manager = "MANAGER".equalsIgnoreCase(role);
        if (manager) {
            if (StringUtils.hasText(requestedAuthor)) {
                return List.of(requestedAuthor.trim());
            }
            return repository.findAuthors();
        }
        if (!StringUtils.hasText(requesterAuthor)) {
            throw new AccessDeniedException("此登入帳號尚未對應到日報作者，無法查詢停滯任務。");
        }
        if (StringUtils.hasText(requestedAuthor) && !requestedAuthor.trim().equals(requesterAuthor)) {
            throw new AccessDeniedException("員工只能查詢自己的停滯任務。");
        }
        return List.of(requesterAuthor);
    }

    /** @param rows 同一位作者的任務列，依日報日期由舊到新 */
    static List<Item> analyze(String author, List<TaskRow> rows, LocalDate asOf) {
        return analyze(author, rows, asOf, DEFAULT_MIN_CONDITIONS);
    }

    static List<Item> analyze(String author, List<TaskRow> rows, LocalDate asOf, int minConditions) {
        List<List<TaskRow>> clusters = new ArrayList<>();
        for (TaskRow row : rows) {
            List<TaskRow> match = null;
            for (List<TaskRow> cluster : clusters) {
                if (HandoverService.similar(cluster.get(cluster.size() - 1).taskName(), row.taskName())) {
                    match = cluster;
                    break;
                }
            }
            if (match == null) {
                match = new ArrayList<>();
                clusters.add(match);
            }
            match.add(row);
        }

        List<Item> items = new ArrayList<>();
        for (List<TaskRow> cluster : clusters) {
            TaskRow first = cluster.get(0);
            TaskRow last = cluster.get(cluster.size() - 1);
            if (last.progressPercent() >= 100) {
                continue;
            }
            boolean noProgress = cluster.size() >= 2
                    && last.progressPercent() - first.progressPercent() < MIN_PROGRESS_GAIN;     // 條件 A
            boolean blockedNow = last.blocked();                                                   // 條件 B
            boolean longRunning = cluster.size() >= MIN_APPEARANCES
                    && ChronoUnit.DAYS.between(first.reportDate(), last.reportDate()) >= MIN_SPAN_DAYS; // 條件 C
            int met = (noProgress ? 1 : 0) + (blockedNow ? 1 : 0) + (longRunning ? 1 : 0);
            boolean byConditions = met >= minConditions;
            boolean blockedTwice = cluster.size() >= 2 && blockedNow && cluster.get(cluster.size() - 2).blocked();

            List<Reason> reasons = new ArrayList<>();
            LocalDate since = null;
            if (byConditions && noProgress) {
                reasons.add(Reason.NO_PROGRESS);
                since = first.reportDate();
            }
            if (blockedTwice) {
                reasons.add(Reason.BLOCKED);
            } else if (byConditions && blockedNow) {
                reasons.add(Reason.CURRENTLY_BLOCKED);
            }
            if (blockedNow && (blockedTwice || byConditions)) {
                int index = cluster.size() - 1;
                while (index > 0 && cluster.get(index - 1).blocked()) {
                    index--;
                }
                LocalDate blockedSince = cluster.get(index).reportDate();
                since = since == null || blockedSince.isBefore(since) ? blockedSince : since;
            }
            if (reasons.isEmpty()) {
                continue;
            }
            items.add(new Item(author, last.taskName(), cluster.size(), first.reportDate(), last.reportDate(),
                    first.progressPercent(), last.progressPercent(), last.blocked(), last.blockerNote(),
                    List.copyOf(reasons), (int) ChronoUnit.DAYS.between(since, asOf)));
        }
        return items;
    }
}
