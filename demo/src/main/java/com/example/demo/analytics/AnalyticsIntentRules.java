package com.example.demo.analytics;

import java.util.Locale;
import java.util.regex.Pattern;

/** 「哪些任務停滯／卡很久」這類分析問題的固定句型 (與其他規則一樣先於 LLM 分類判斷)。 */
public final class AnalyticsIntentRules {

    private static final Pattern STAGNATION = Pattern.compile(
            "停滯|沒有?進展|進度落後|卡(?:住|關)?很久|長期卡|瓶頸任務|任務.{0,4}瓶頸|瓶頸.{0,4}(?:任務|分析)");

    private static final Pattern TREND = Pattern.compile(
            "進度趨勢|績效指標|工作績效|週績效|每週.{0,4}(?:進度|趨勢|表現|績效)|本週.{0,4}(?:進度|表現|績效)|折線圖");

    private AnalyticsIntentRules() {
    }

    public static boolean isStagnationRequest(String userQuery) {
        return userQuery != null
                && STAGNATION.matcher(userQuery.toLowerCase(Locale.ROOT)).find();
    }

    public static boolean isTrendRequest(String userQuery) {
        return userQuery != null && TREND.matcher(userQuery.toLowerCase(Locale.ROOT)).find();
    }
}
