package com.example.demo.report;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 交接摘要的明確關鍵字規則。
 *
 * <p>實測 Gemini 的意圖分類會把「幫我整理我的交接」判成一般聊天、把「整理陳大明的交接」判成日報查詢，
 * 結果走到向量檢索而不是 SQL 統計。這類句型很固定，所以先用規則判斷，命中就直接走交接摘要；
 * 沒命中才交給 LLM 分類。
 */
public final class HandoverIntentRules {

    private static final Pattern HANDOVER_REQUEST = Pattern.compile(
            "(整理|產生|生成|列出|查看|查詢|看一下|看看|給我|提供).{0,10}(交接|待辦|未完成)"
                    + "|交接.{0,2}(摘要|清單|事項|總覽)"
                    + "|請假代理.{0,6}(清單|待辦|交接)"
                    + "|待交接"
                    + "|(未完成|待辦).{0,2}(任務|事項|工作|清單)");
    private static final Pattern STAGNATION_ANALYSIS = Pattern.compile(
            "(?:停滯|卡關|沒有進展|進度落後).{0,8}(?:條件|分析|期間)"
                    + "|(?:符合|分析).{0,8}(?:停滯|卡關)");

    // 明確的 Issue 建立請求屬於工單流程；提到請假本身不應阻止交接清單查詢。
    private static final Pattern EXISTING_HANDOVER_FLOWS = Pattern.compile(
            "開立|建立|issue|工單", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLLEAGUE_STATUS = Pattern.compile("進度|任務|狀況|日報");

    private HandoverIntentRules() {
    }

    public static boolean isHandoverSummaryRequest(String userQuery) {
        if (userQuery == null || userQuery.isBlank()) {
            return false;
        }
        String normalized = userQuery.toLowerCase(Locale.ROOT);
        return !STAGNATION_ANALYSIS.matcher(normalized).find()
                && HANDOVER_REQUEST.matcher(normalized).find()
                && !EXISTING_HANDOVER_FLOWS.matcher(normalized).find();
    }

    /** Routes a named colleague's status question to authorization-aware handover handling. */
    public static boolean isColleagueStatusRequest(String userQuery, List<String> authors) {
        if (userQuery == null || userQuery.isBlank() || authors == null || authors.isEmpty()
                || !COLLEAGUE_STATUS.matcher(userQuery).find()) {
            return false;
        }
        return authors.stream()
                .filter(author -> author != null && !author.isBlank())
                .anyMatch(userQuery::contains);
    }
}
