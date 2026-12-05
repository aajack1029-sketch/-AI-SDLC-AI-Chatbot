package com.example.demo;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 從問題文字中取出「一個」明確的日期 (Step 5h-5)，例如「10/05 當天」「2026-10-05」「10月5日」。
 * 問題中有兩個以上不同日期 (區間) 時回傳空，由呼叫端維持原本的語意檢索。
 */
public final class QueryDates {

    private static final Pattern FULL = Pattern.compile("(?<!\\d)(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})(?!\\d)");
    private static final Pattern MONTH_DAY_SLASH = Pattern.compile("(?<![\\d/.])(\\d{1,2})/(\\d{1,2})(?![\\d/])");
    private static final Pattern MONTH_DAY_CJK = Pattern.compile("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*(?:日|號)");

    private QueryDates() {
    }

    /** 問題中恰好有一個日期時回傳它；沒有或有多個 (例如區間) 回傳空。 */
    public static Optional<LocalDate> singleDate(String query, LocalDate today) {
        List<LocalDate> dates = dates(query, today);
        return dates.size() == 1 ? Optional.of(dates.get(0)) : Optional.empty();
    }

    /**
     * 問題中所有不同的日期，由早到晚。沒寫年份用 today 的年份；若這樣會變成未來的日期，就用前一年。
     */
    public static List<LocalDate> dates(String query, LocalDate today) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        Set<LocalDate> dates = new TreeSet<>();
        Matcher full = FULL.matcher(query);
        while (full.find()) {
            add(dates, Integer.parseInt(full.group(1)), Integer.parseInt(full.group(2)), Integer.parseInt(full.group(3)));
        }
        String withoutFull = FULL.matcher(query).replaceAll(" ");
        for (Pattern pattern : new Pattern[] {MONTH_DAY_SLASH, MONTH_DAY_CJK}) {
            Matcher matcher = pattern.matcher(withoutFull);
            while (matcher.find()) {
                LocalDate date = withYear(today, Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)));
                if (date != null) {
                    dates.add(date);
                }
            }
        }
        return List.copyOf(dates);
    }

    private static void add(Set<LocalDate> dates, int year, int month, int day) {
        try {
            dates.add(LocalDate.of(year, month, day));
        } catch (DateTimeException ignored) {
            // 不是合法日期就當作沒有
        }
    }

    private static LocalDate withYear(LocalDate today, int month, int day) {
        try {
            LocalDate date = LocalDate.of(today.getYear(), month, day);
            return date.isAfter(today) ? date.minusYears(1) : date;
        } catch (DateTimeException ignored) {
            return null;
        }
    }
}
