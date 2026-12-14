package com.example.demo.onboarding;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 新人導引「操作指令」的規則：查進度、標記某一步完成、查 Mentor、問某個模組該問誰。
 * 這些是明確的指令，不交給 LLM 猜，避免誤標記或誤判。
 */
public final class OnboardingFlowRules {

    public enum Kind { COMPLETE_STEP, MENTOR_DIRECTORY, MENTOR_RECOMMEND, MENTOR_ASSIGNED, STATUS }

    public record Command(Kind kind, int stepNumber) {}

    /** 阿拉伯數字或中文數字 (一～十九、兩)。 */
    private static final String NUM = "(\\d{1,2}|[一二兩三四五六七八九十]{1,3})";
    private static final Pattern COMPLETE = Pattern.compile(
            "(?:完成|做完|搞定).{0,3}(?:第\\s*" + NUM + "\\s*步|步驟\\s*" + NUM + ")"
                    + "|(?:第\\s*" + NUM + "\\s*步|步驟\\s*" + NUM + ").{0,6}(?:完成|做完|搞定)");
    private static final Pattern RECOMMEND = Pattern.compile(
            "問誰|找誰|誰.{0,4}(?:熟|懂)|推薦.{0,4}(?:mentor|窗口|同事|導師)");
    private static final Pattern MENTOR_DIRECTORY = Pattern.compile(
            "模組.{0,8}(?:負責人|窗口)|(?:模組)?負責人.{0,6}(?:是誰|有哪些)"
                    + "|各模組.{0,6}(?:負責人|窗口|誰負責)|窗口.{0,5}(?:是誰|有哪些)|誰負責");
    private static final Pattern ASSIGNED = Pattern.compile(
            "mentor.{0,8}(?:是誰|聯絡|聯繫)|(?:我的|我).{0,3}mentor|導師.{0,4}(?:是誰|聯絡)");
    private static final Pattern STATUS = Pattern.compile(
            "(?:新人)?導引.{0,6}(?:進度|下一步|狀態|清單)|(?:我的|目前).{0,4}導引"
                    + "|(?:開始|啟動).{0,4}導引|入職.{0,4}進度|新人.{0,4}(?:進度|清單|下一步)"
                    + "|下一步.{0,6}(?:導引|新人)|導引.{0,3}(?:到哪|做到哪)");

    private OnboardingFlowRules() {
    }

    public static Optional<Command> parse(String userQuery) {
        if (userQuery == null || userQuery.isBlank()) {
            return Optional.empty();
        }
        String normalized = userQuery.toLowerCase(Locale.ROOT);

        Matcher complete = COMPLETE.matcher(normalized);
        if (complete.find()) {
            for (int group = 1; group <= 4; group++) {
                if (complete.group(group) != null) {
                    int step = toNumber(complete.group(group));
                    if (step > 0) {
                        return Optional.of(new Command(Kind.COMPLETE_STEP, step));
                    }
                }
            }
        }
        if (MENTOR_DIRECTORY.matcher(normalized).find()) {
            return Optional.of(new Command(Kind.MENTOR_DIRECTORY, 0));
        }
        Matcher recommend = RECOMMEND.matcher(normalized);
        if (recommend.find() && !followsAnotherQuestion(normalized, recommend.start())) {
            return Optional.of(new Command(Kind.MENTOR_RECOMMEND, 0));
        }
        if (ASSIGNED.matcher(normalized).find()) {
            return Optional.of(new Command(Kind.MENTOR_ASSIGNED, 0));
        }
        if (STATUS.matcher(normalized).find()) {
            return Optional.of(new Command(Kind.STATUS, 0));
        }
        return Optional.empty();
    }

    /**
     * 「問誰／找誰」前面已經有另一個問句時（例如「第一天要取得哪些帳號？缺少的話該找誰？」），
     * 這是在問文件內容，後半只是補充，不是單純的「推薦窗口」指令，交給文件檢索回答。
     */
    private static boolean followsAnotherQuestion(String normalized, int recommendStart) {
        String before = normalized.substring(0, recommendStart);
        return before.indexOf('？') >= 0 || before.indexOf('?') >= 0;
    }

    /** "3"、"三"、"十"、"十二"、"兩" → 數字；無法解析時回傳 0。 */
    static int toNumber(String text) {
        if (text.chars().allMatch(Character::isDigit)) {
            return Integer.parseInt(text);
        }
        int tens = text.indexOf('十');
        if (tens < 0) {
            return text.length() == 1 ? digit(text.charAt(0)) : 0;
        }
        int high = tens == 0 ? 1 : (tens == 1 ? digit(text.charAt(0)) : 0);
        int low = tens == text.length() - 1 ? 0 : (tens + 2 == text.length() ? digit(text.charAt(tens + 1)) : 0);
        return high == 0 || (tens < text.length() - 1 && low == 0) ? 0 : high * 10 + low;
    }

    private static int digit(char c) {
        return switch (c) {
            case '一' -> 1;
            case '二', '兩' -> 2;
            case '三' -> 3;
            case '四' -> 4;
            case '五' -> 5;
            case '六' -> 6;
            case '七' -> 7;
            case '八' -> 8;
            case '九' -> 9;
            default -> 0;
        };
    }
}
