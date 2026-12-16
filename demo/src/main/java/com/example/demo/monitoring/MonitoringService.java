package com.example.demo.monitoring;

import com.example.demo.ChatStatus;
import com.example.demo.RequestMetrics;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 系統監控 (審查待辦 12)：只在記憶體裡保留最近 N 次聊天請求的「統計資料」，
 * 不保存問題或回答內容，也不保存使用者身分，所以不會多出新的個資。
 *
 * <p>限制：重新啟動後歸零；多個後端實例各自獨立；不含沒有走到業務邏輯的請求
 * （未登入、權限不足、請求格式錯誤、被頻率限制擋下）。
 */
@Service
public class MonitoringService {

    static final int RECENT_POINTS = 60;
    private static final String UNKNOWN_INTENT = "UNKNOWN";

    private final int capacity;
    private final Instant startedAt = Instant.now();
    private final Deque<Sample> samples = new ArrayDeque<>();
    private long totalRecorded;

    @Autowired
    public MonitoringService(@Value("${app.monitoring.capacity:500}") int capacity) {
        this.capacity = Math.max(1, capacity);
    }

    /** 一次聊天請求的統計。 */
    public record Sample(Instant at, String intent, ChatStatus status, long serverMs, int geminiCalls,
            Map<String, Long> stagesMs) {
    }

    public record Latency(long p50, long p95, long max, double mean) {
    }

    public record IntentStat(String intent, int count, long p50Ms, double geminiCallsMean) {
    }

    public record Point(Instant at, String intent, ChatStatus status, long serverMs) {
    }

    public record Summary(
            Instant since,
            int capacity,
            long totalRecorded,
            int windowSize,
            double errorRate,
            Latency latency,
            double geminiCallsMean,
            Map<String, Integer> byStatus,
            List<IntentStat> byIntent,
            Map<String, Double> stagesMeanMs,
            List<Point> recent) {
    }

    /** 記錄一次請求；snapshot 為 null 時 (沒有量測) 呼叫次數與分段耗時以 0／空值記錄。 */
    public void record(String intent, ChatStatus status, long serverMs, RequestMetrics.Snapshot snapshot) {
        Sample sample = new Sample(
                Instant.now(),
                intent == null || intent.isBlank() ? UNKNOWN_INTENT : intent,
                status == null ? ChatStatus.ERROR : status,
                Math.max(0, serverMs),
                snapshot == null ? 0 : snapshot.geminiCalls(),
                snapshot == null ? Map.of() : Map.copyOf(snapshot.stagesMs()));
        synchronized (samples) {
            samples.addLast(sample);
            while (samples.size() > capacity) {
                samples.removeFirst();
            }
            totalRecorded++;
        }
    }

    public Summary summary() {
        List<Sample> window;
        long total;
        synchronized (samples) {
            window = new ArrayList<>(samples);
            total = totalRecorded;
        }
        if (window.isEmpty()) {
            return new Summary(startedAt, capacity, total, 0, 0.0, new Latency(0, 0, 0, 0.0), 0.0,
                    Map.of(), List.of(), Map.of(), List.of());
        }

        List<Long> times = window.stream().map(Sample::serverMs).sorted().toList();
        Latency latency = new Latency(
                percentile(times, 50), percentile(times, 95), times.get(times.size() - 1),
                window.stream().mapToLong(Sample::serverMs).average().orElse(0));

        Map<String, Integer> byStatus = new LinkedHashMap<>();
        for (ChatStatus status : ChatStatus.values()) {
            long count = window.stream().filter(sample -> sample.status() == status).count();
            if (count > 0) {
                byStatus.put(status.name(), (int) count);
            }
        }
        long errors = window.stream().filter(sample -> sample.status() == ChatStatus.ERROR).count();

        Map<String, List<Sample>> grouped = new LinkedHashMap<>();
        for (Sample sample : window) {
            grouped.computeIfAbsent(sample.intent(), key -> new ArrayList<>()).add(sample);
        }
        List<IntentStat> byIntent = grouped.entrySet().stream()
                .map(entry -> new IntentStat(
                        entry.getKey(),
                        entry.getValue().size(),
                        percentile(entry.getValue().stream().map(Sample::serverMs).sorted().toList(), 50),
                        round(entry.getValue().stream().mapToInt(Sample::geminiCalls).average().orElse(0))))
                .sorted(Comparator.<IntentStat>comparingInt(IntentStat::count).reversed()
                        .thenComparing(IntentStat::intent))
                .toList();

        Map<String, Double> stageTotals = new LinkedHashMap<>();
        for (Sample sample : window) {
            sample.stagesMs().forEach((stage, ms) -> stageTotals.merge(stage, (double) ms, Double::sum));
        }
        Map<String, Double> stagesMean = new LinkedHashMap<>();
        stageTotals.forEach((stage, sum) -> stagesMean.put(stage, round(sum / window.size())));

        List<Point> recent = window.subList(Math.max(0, window.size() - RECENT_POINTS), window.size()).stream()
                .map(sample -> new Point(sample.at(), sample.intent(), sample.status(), sample.serverMs()))
                .toList();

        return new Summary(
                startedAt, capacity, total, window.size(),
                round((double) errors / window.size()),
                latency,
                round(window.stream().mapToInt(Sample::geminiCalls).average().orElse(0)),
                byStatus, byIntent, stagesMean, recent);
    }

    /** 最近名次法 (nearest-rank)：已排序的資料，第 p 百分位數。 */
    static long percentile(List<Long> sorted, int p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.min(sorted.size() - 1, Math.max(0, index)));
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
