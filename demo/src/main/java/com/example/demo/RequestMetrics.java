package com.example.demo;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 單一請求內的呼叫次數與分段耗時 (Step 5h)，只給評測用：
 * 設定 {@code app.eval.metrics-enabled=true} 後，聊天 API 會把結果放在回應標頭 {@code X-Eval-Metrics}。
 * 沒有開啟時 {@link #begin()} 不會被呼叫，所有 count/time 都是空操作，對正常請求幾乎沒有成本。
 *
 * <p>計數的是「應用程式自己發出的」Gemini 呼叫（意圖分類、重排、回答、一般對話、交接建議）與向量檢索次數
 * （每次檢索會把問題轉成向量，也會呼叫一次 Gemini Embedding）；不含 Spring AI 為了 tool-calling
 * 在單次回答內部多出的往返。
 */
public final class RequestMetrics {

    public static final String HEADER = "X-Eval-Metrics";

    private static final ThreadLocal<RequestMetrics> CURRENT = new ThreadLocal<>();

    private final Map<String, Integer> counts = new LinkedHashMap<>();
    private final Map<String, Long> stagesNanos = new LinkedHashMap<>();
    private final long startedNanos = System.nanoTime();

    private RequestMetrics() {
    }

    public static void begin() {
        CURRENT.set(new RequestMetrics());
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static void count(String name) {
        RequestMetrics metrics = CURRENT.get();
        if (metrics != null) {
            metrics.counts.merge(name, 1, Integer::sum);
        }
    }

    /** 累加數值型項目 (例如 token 數)；值為 null 時忽略。 */
    public static void add(String name, Integer amount) {
        RequestMetrics metrics = CURRENT.get();
        if (metrics != null && amount != null) {
            metrics.counts.merge(name, amount, Integer::sum);
        }
    }

    /** 執行並累計這個階段的耗時 (同一階段多次呼叫會加總)。 */
    public static <T> T time(String stage, Supplier<T> action) {
        RequestMetrics metrics = CURRENT.get();
        if (metrics == null) {
            return action.get();
        }
        long start = System.nanoTime();
        try {
            return action.get();
        } finally {
            metrics.stagesNanos.merge(stage, System.nanoTime() - start, Long::sum);
        }
    }

    /** 目前請求的統計，沒有開始統計時回傳 null。 */
    public static Snapshot snapshot() {
        RequestMetrics metrics = CURRENT.get();
        if (metrics == null) {
            return null;
        }
        Map<String, Long> stagesMs = new LinkedHashMap<>();
        metrics.stagesNanos.forEach((stage, nanos) -> stagesMs.put(stage, nanos / 1_000_000));
        int geminiCalls = metrics.counts.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("gemini.") || entry.getKey().equals("vector.search"))
                .mapToInt(Map.Entry::getValue).sum();
        return new Snapshot(geminiCalls, Map.copyOf(metrics.counts), stagesMs,
                (System.nanoTime() - metrics.startedNanos) / 1_000_000);
    }

    /**
     * @param geminiCalls 應用層 Gemini 呼叫總數 (模型呼叫 ＋ 向量檢索的 Embedding)
     * @param counts      各項目次數，例如 gemini.answer、gemini.intent、vector.search
     * @param stagesMs    各階段耗時 (毫秒)
     * @param serverMs    伺服器處理這個請求的總耗時 (毫秒)
     */
    public record Snapshot(int geminiCalls, Map<String, Integer> counts, Map<String, Long> stagesMs, long serverMs) {
    }
}
