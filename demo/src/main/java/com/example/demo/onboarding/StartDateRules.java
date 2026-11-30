package com.example.demo.onboarding;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 新人到職日提案 (Step 5c) 的日期推算與句型規則。用規則判斷，不經過模型。 */
public final class StartDateRules {

    private static final Pattern LIST = Pattern.compile(
            "(?=.*到職日)(?=.*(?:待核准|待審核|待確認|待處理|核准|審核|審批|提案))");
    private static final Pattern CONFIRM = Pattern.compile("^\\s*核准到職日\\s*[。.!！]?\\s*$");
    private static final Pattern REJECT = Pattern.compile("^\\s*駁回(?:到職日)?(?:提案)?\\s*[。.!！]?\\s*$");
    private static final Pattern ADJUST = Pattern.compile(
            "到職日.{0,3}(?:改成|改為|改到|調整為|調整成|設為|設成)\\s*(?:(\\d{4})\\s*[-/年]\\s*)?"
                    + "(\\d{1,2})\\s*[-/月]\\s*(\\d{1,2})\\s*日?");

    private StartDateRules() {}

    /** 週六、週日順延到下個週一；平日就是當天。 */
    public static LocalDate nextWorkday(LocalDate date) {
        LocalDate day = date;
        while (day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY) {
            day = day.plusDays(1);
        }
        return day;
    }

    /** 例如「待核准的到職日」「新人到職日提案」「審核到職日」。 */
    public static boolean isListRequest(String text) {
        return text != null && !text.contains("我的到職日") && LIST.matcher(text).find();
    }

    public static boolean isConfirmation(String text) {
        return text != null && CONFIRM.matcher(text).matches();
    }

    public static boolean isRejection(String text) {
        return text != null && REJECT.matcher(text).matches();
    }

    /** 「到職日改成 2026-12-01」「到職日改為 12/1」(沒寫年份時用今天的年份)。日期不存在時回傳空。 */
    public static Optional<LocalDate> parseAdjustment(String text, LocalDate today) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = ADJUST.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        int year = matcher.group(1) == null ? today.getYear() : Integer.parseInt(matcher.group(1));
        try {
            return Optional.of(LocalDate.of(year, Integer.parseInt(matcher.group(2)),
                    Integer.parseInt(matcher.group(3))));
        } catch (java.time.DateTimeException exception) {
            return Optional.empty();
        }
    }

    public static boolean isAdjustment(String text) {
        return text != null && ADJUST.matcher(text).find();
    }
}
