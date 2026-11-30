package com.example.demo.actions;

import java.util.Locale;
import java.util.regex.Pattern;

/** 「把我的操作紀錄分享給主管」相關句型 (Step 5a-2)。用規則判斷，不經過模型。 */
public final class ActionShareRules {

    private static final Pattern SUBJECT = Pattern.compile("操作紀錄|操作記錄|稽核紀錄|稽核記錄");
    private static final Pattern SHARE_VERB = Pattern.compile("分享|提供|傳|給|交|讓.{0,3}看");
    private static final Pattern REVOKE = Pattern.compile("(?:取消|停止|撤銷|關閉|收回).{0,6}分享|不要.{0,4}分享");
    private static final Pattern CONFIRM = Pattern.compile("^\\s*確認分享\\s*[。.!！]?\\s*$");

    private ActionShareRules() {}

    /** 例如「把我的操作紀錄分享給主管」：同時提到「操作紀錄」「主管」和分享的動作，且不是取消。 */
    public static boolean isShareRequest(String text) {
        if (text == null || !text.contains("主管") || REVOKE.matcher(text).find()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return SUBJECT.matcher(lower).find() && SHARE_VERB.matcher(lower).find();
    }

    /** 例如「取消分享我的操作紀錄」「停止分享操作紀錄給主管」：要有「取消分享」的意思，且提到操作紀錄或主管。 */
    public static boolean isRevokeRequest(String text) {
        return text != null && REVOKE.matcher(text).find()
                && (text.contains("主管") || SUBJECT.matcher(text).find());
    }

    /** 已有待確認的分享卡片時，「取消」「取消分享」「不要分享」都算放棄。 */
    public static boolean isCancelOfPending(String text) {
        return text != null && (com.example.demo.itsupport.ItTicketRules.isCancellation(text)
                || REVOKE.matcher(text).find());
    }

    public static boolean isConfirmation(String text) {
        return text != null && CONFIRM.matcher(text).matches();
    }
}
