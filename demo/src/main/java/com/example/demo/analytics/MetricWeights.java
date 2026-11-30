package com.example.demo.analytics;

import com.example.demo.report.TaskPriority;

/**
 * 「加權回報量」的難度係數 (Step 5d)：每一項回報的任務依優先度乘上係數，
 * 標記卡關且還沒完成的任務再乘上 {@code blockedFactor} (卡關的任務通常比較難、花較多力氣處理)。
 * 預設值是我們先提的草案 (高 1.5／中 1.0／低 0.7／卡關 ×1.2)，由團隊討論後用設定檔調整，不是績效評分。
 */
public record MetricWeights(double high, double medium, double low, double blockedFactor) {

    public static final MetricWeights DEFAULT = new MetricWeights(1.5, 1.0, 0.7, 1.2);

    static final double MIN = 0.1;
    static final double MAX = 5.0;

    public MetricWeights {
        high = clamp(high);
        medium = clamp(medium);
        low = clamp(low);
        blockedFactor = clamp(blockedFactor);
    }

    /** @param openAndBlocked 這項任務標記卡關且進度未達 100% */
    public double weightOf(TaskPriority priority, boolean openAndBlocked) {
        double base = switch (priority == null ? TaskPriority.MEDIUM : priority) {
            case HIGH -> high;
            case MEDIUM -> medium;
            case LOW -> low;
        };
        return openAndBlocked ? base * blockedFactor : base;
    }

    private static double clamp(double value) {
        if (Double.isNaN(value)) {
            return 1.0;
        }
        return Math.max(MIN, Math.min(MAX, value));
    }
}
