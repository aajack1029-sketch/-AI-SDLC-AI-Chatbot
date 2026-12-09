package com.example.demo;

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

    private DailyStatusIntentRules() {}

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
