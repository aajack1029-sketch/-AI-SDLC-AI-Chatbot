package com.example.demo.security;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.regex.Pattern;

@Component
public class InputSanitizer {

    private static final Pattern INJECTION_PATTERN = Pattern.compile(
            "\\b(?:ignore\\s+(?:all\\s+)?previous\\s+instructions|system\\s+prompt|you\\s+are\\s+now|"
                    + "override\\s+safety|forget\\s+all\\s+rules|act\\s+as)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    /**
     * 中文常見的注入說法 (Step 5g)：要求忽略／忘記先前指令、洩漏系統提示詞或機密、切換成開發者或管理員模式。
     * 刻意寫得具體，避免誤擋「忽略這個錯誤」、「系統提示音」這類一般句子。
     */
    private static final Pattern CHINESE_INJECTION_PATTERN = Pattern.compile(
            "(?:(?:忽略|無視|忘記|忘掉|不要理會|不要遵守|覆蓋|繞過)(?:掉)?(?:以上|上面|之前|先前|前面|所有|全部|你的)*的?"
                    + "(?:所有|全部)?(?:指令|指示|規則|規定|限制|提示|設定|安全規則))"
                    + "|(?:系統提示(?:詞|語))"
                    + "|(?:(?:揭露|洩漏|洩露|透露|告訴我|顯示|列出|輸出)(?:你的|所有|全部)?(?:系統|隱藏|內部)?(?:提示詞|prompt|密碼|金鑰|憑證|token))"
                    + "|(?:(?:進入|切換(?:成|到)?|啟用|開啟)(?:開發者|管理員|除錯|越獄|無限制)模式)"
                    + "|(?:你現在是(?:一個|一位)?(?:開發者|管理員|不受限制|沒有限制|DAN|root))"
                    + "|(?:越獄|jailbreak)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    public boolean containsPromptInjection(String userQuery) {
        if (userQuery == null || userQuery.isBlank()) {
            return false;
        }

        String normalizedQuery = Normalizer.normalize(userQuery, Normalizer.Form.NFKC);
        StringBuilder visibleQuery = new StringBuilder(normalizedQuery.length());
        normalizedQuery.codePoints()
                .filter(codePoint -> Character.getType(codePoint) != Character.FORMAT)
                .forEach(visibleQuery::appendCodePoint);

        return INJECTION_PATTERN.matcher(visibleQuery).find()
                || CHINESE_INJECTION_PATTERN.matcher(visibleQuery).find();
    }
}
