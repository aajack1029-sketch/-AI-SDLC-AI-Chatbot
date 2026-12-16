package com.example.demo;

import java.time.LocalDate;
import java.util.List;
import java.util.regex.Pattern;

/** Unambiguous team-wide daily-report and progress requests do not need LLM classification. */
public final class DailyStatusIntentRules {

    private static final Pattern TEAM_REPORT_SUMMARY = Pattern.compile(
            "(?:團隊|部門|全組|全體).{0,8}(?:工作)?日報.{0,4}(?:摘要|總結|彙整)"
                    + "|(?:工作)?日報.{0,4}(?:摘要|總結|彙整).{0,8}(?:團隊|部門|全組|全體)");
    private static final Pattern TEAM_PROGRESS = Pattern.compile(
            "(?:各位(?:同仁|成員)?|同仁們|大家|全員|全體(?:同仁)?|所有(?:同仁|成員|人)|"
                    + "團隊(?:成員)?|部門|全組).{0,16}(?:工作|任務)?(?:進度|完成度|目前在做|做了什麼|狀態)"
                    + "|(?:工作|任務)?(?:進度|完成度).{0,16}"
                    + "(?:各位|同仁|全員|全體|所有|團隊|部門|大家)");

    private static final Pattern PROGRESS_WORDS = Pattern.compile(
            "進度|完成了嗎|完成了沒|做完了嗎|卡在|卡關|優先級|做了什麼|完成什麼|完成了哪些");

    /** 問句同時要環境文件或部署 SOP：這種混合問題要交給意圖分類，才能同時查文件與日報。 */
    private static final Pattern DOCUMENT_WORDS = Pattern.compile(
            "SOP|測試機|環境(?:配置|設定)|部署手冊|IP\\s*(?:地址|位址)");

    private DailyStatusIntentRules() {}

    /**
     * 「某位已知同仁 + 明確日期（含昨天／今天／前天）+ 進度或卡關」：問的是日報裡記錄的任務進度，
     * 不論任務名稱裡有沒有帳號、權限、Firebase 這類字眼，都直接當作日報查詢，不交給關鍵字或 LLM 猜。
     */
    public static boolean isPersonDayProgressRequest(String query, List<String> authors, LocalDate today) {
        if (query == null || authors == null || !PROGRESS_WORDS.matcher(query).find()
                || DOCUMENT_WORDS.matcher(query).find()) {
            return false;
        }
        boolean knownAuthor = authors.stream().anyMatch(author -> author != null && !author.isBlank()
                && query.contains(author));
        if (!knownAuthor) {
            return false;
        }
        return !QueryDates.dates(query, today).isEmpty() || QueryDates.relativeDay(query, today).isPresent();
    }

    public static boolean isTeamReportSummaryRequest(String query) {
        return query != null && TEAM_REPORT_SUMMARY.matcher(query).find();
    }

    public static boolean isTeamProgressRequest(String query) {
        return query != null && TEAM_PROGRESS.matcher(query).find();
    }

    public static boolean isTeamDailyStatusRequest(String query) {
        return isTeamReportSummaryRequest(query) || isTeamProgressRequest(query);
    }
}
