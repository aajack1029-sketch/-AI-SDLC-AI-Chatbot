package com.example.demo.itsupport;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** IT 工單的聊天指令規則：開工單、確認、取消。確認/取消只在有待確認草稿時才會被採用。 */
public final class ItTicketRules {

    private static final Pattern REQUEST = Pattern.compile(
            "(?:開|建立|提交|申請|新增|送出?|填|提)\\s*.{0,4}?(?:it|資訊)\\s*(?:支援|報修)?\\s*(?:工單|ticket)"
                    + "|(?:it|資訊)\\s*(?:工單|ticket)\\s*(?:一張|申請)?"
                    + "|(?:報修|找\\s*it\\s*(?:協助|幫忙)|聯絡\\s*it)");
    private static final Pattern QUESTION = Pattern.compile("[?？]|嗎|是否|會不會|能不能|怎麼|如何|什麼|何時|多久|為什麼");
    private static final Pattern ACTION_LEAD = Pattern.compile(
            "^(?:請|麻煩|幫我|幫忙|我要|我想|我需要|想要|可以)?\\s*(?:開|建立|提交|申請|新增|送出?|填|提)");
    /** 查詢日報／進度的語境：「建立 IT 支援工單自動分類流程」進度 65% 是哪一份日報？ */
    private static final Pattern REPORT_LOOKUP = Pattern.compile("日報|進度|完成度|\\d+\\s*%");
    private static final Pattern CONFIRM = Pattern.compile("^(?:確認建立|確定建立|確認送出|確認)$");
    private static final Pattern CANCEL = Pattern.compile("^(?:取消建立|取消|不用了|算了|不要建立)$");

    private ItTicketRules() {
    }

    public static boolean isRequest(String userQuery) {
        if (userQuery == null) {
            return false;
        }
        String normalized = userQuery.toLowerCase(Locale.ROOT);
        // 「交接工單」是 GitHub 交接 Issue 流程，不是 IT 工單。
        if (normalized.contains("交接") || !REQUEST.matcher(normalized).find()) {
            return false;
        }
        // 任務名稱剛好含「IT 支援工單」的日報／進度查詢，不是要開工單。
        // 但明確的開單指令 (有冒號描述，或以「請／幫我／我要…開」起頭) 不受影響。
        String text = userQuery.trim();
        boolean explicitCommand = text.contains("：") || text.contains(":") || ACTION_LEAD.matcher(text).find();
        return explicitCommand || !REPORT_LOOKUP.matcher(text).find();
    }

    /**
     * 詢問工單流程的問句（例如「IT 工單草稿會立刻建立嗎？」）：有疑問字眼、沒有「冒號 + 問題描述」，
     * 也不是以「開／建立／申請…」這類動作開頭。這種句子要回答流程，不能直接產生工單草稿。
     */
    public static boolean isProcessQuestion(String userQuery) {
        if (userQuery == null) {
            return false;
        }
        String text = userQuery.trim();
        if (text.contains("：") || text.contains(":")) {
            return false;
        }
        return QUESTION.matcher(text).find() && !ACTION_LEAD.matcher(text).find();
    }

    public static boolean isConfirmation(String userQuery) {
        return CONFIRM.matcher(strip(userQuery)).matches();
    }

    public static boolean isCancellation(String userQuery) {
        return CANCEL.matcher(strip(userQuery)).matches();
    }

    /** 取出問題描述：冒號後面的文字；沒有冒號就用整句。 */
    public static String extractDescription(String userQuery) {
        String text = userQuery == null ? "" : userQuery.trim();
        int colon = Math.max(text.indexOf('：'), text.indexOf(':'));
        return (colon >= 0 ? text.substring(colon + 1) : text).trim();
    }

    /** 依關鍵字粗分類；只是方便 IT 分流，不影響是否建立。 */
    public static String categorize(String description) {
        String text = description == null ? "" : description.toLowerCase(Locale.ROOT);
        if (containsAny(text, "帳號", "密碼", "權限", "登入", "account", "sso")) {
            return "帳號與權限";
        }
        if (containsAny(text, "vpn", "網路", "wifi", "wi-fi", "連線")) {
            return "網路與 VPN";
        }
        if (containsAny(text, "筆電", "螢幕", "鍵盤", "滑鼠", "設備", "電腦", "耳機")) {
            return "設備";
        }
        if (containsAny(text, "安裝", "軟體", "授權", "license", "ide")) {
            return "軟體";
        }
        return "其他";
    }

    private static boolean containsAny(String text, String... words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String strip(String userQuery) {
        return userQuery == null ? "" : userQuery.trim().replaceAll("[\\s。！!，,.？?]+$", "");
    }
}
