package com.example.demo.analytics;

import java.util.Locale;
import java.util.regex.Pattern;

/** 「哪些任務停滯／卡很久」這類分析問題的固定句型 (與其他規則一樣先於 LLM 分類判斷)。 */
public final class AnalyticsIntentRules {

    private static final Pattern STAGNATION = Pattern.compile(
            "停滯|沒有?進展|進度落後|卡(?:住|關)?很久|長期卡|瓶頸任務|任務.{0,4}瓶頸|瓶頸.{0,4}(?:任務|分析)");

    private static final Pattern TREND = Pattern.compile(
            "進度趨勢|績效指標|工作績效|週績效|每週.{0,4}(?:進度|趨勢|表現|績效)|本週.{0,4}(?:進度|表現|績效)|折線圖|趨勢圖|加權回報量|加權平均進度");

    /** 「這週的趨勢」「最近趨勢」這類很短、只有一個趨勢詞的問法 (較長的句子交給其他規則與分類器)。 */
    private static final Pattern SHORT_TREND = Pattern.compile("趨勢|走勢");
    private static final int SHORT_TREND_MAX_LENGTH = 15;

    private AnalyticsIntentRules() {
    }

    public static boolean isStagnationRequest(String userQuery) {
        return userQuery != null
                && STAGNATION.matcher(userQuery.toLowerCase(Locale.ROOT)).find();
    }

    public static boolean isTrendRequest(String userQuery) {
        if (userQuery == null) {
            return false;
        }
        String text = userQuery.toLowerCase(Locale.ROOT);
        return TREND.matcher(text).find()
                || (text.strip().length() <= SHORT_TREND_MAX_LENGTH && SHORT_TREND.matcher(text).find());
    }
}
