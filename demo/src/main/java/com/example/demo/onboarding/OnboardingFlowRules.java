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

    public enum Kind { COMPLETE_STEP, MENTOR_RECOMMEND, MENTOR_ASSIGNED, STATUS }

    public record Command(Kind kind, int stepNumber) {}

    private static final Pattern COMPLETE = Pattern.compile(
            "(?:完成|做完|搞定).{0,3}(?:第\\s*(\\d{1,2})\\s*步|步驟\\s*(\\d{1,2}))"
                    + "|(?:第\\s*(\\d{1,2})\\s*步|步驟\\s*(\\d{1,2})).{0,6}(?:完成|做完|搞定)");
    private static final Pattern RECOMMEND = Pattern.compile(
            "問誰|找誰|誰.{0,4}(?:熟|懂)|推薦.{0,4}(?:mentor|窗口|同事|導師)");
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
                    return Optional.of(new Command(Kind.COMPLETE_STEP, Integer.parseInt(complete.group(group))));
                }
            }
        }
        if (RECOMMEND.matcher(normalized).find()) {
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
}
