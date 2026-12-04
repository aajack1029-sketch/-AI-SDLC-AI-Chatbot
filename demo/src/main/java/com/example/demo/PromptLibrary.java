package com.example.demo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提示詞載入器 (Step 5h)：LLM 的系統提示詞放在 {@code resources/prompts/<名稱>.txt}，不再寫死在程式裡。
 * 調整措辭只需要改文字檔，內容與原本的 Java 文字區塊完全一致；含 {@code %s} 的檔案由呼叫端用
 * {@code String.formatted} 代入，和以前相同。檔案缺少時啟動／第一次使用就明確失敗，不會悄悄用空提示詞。
 */
public final class PromptLibrary {

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

    private PromptLibrary() {
    }

    public static String load(String name) {
        return CACHE.computeIfAbsent(name, PromptLibrary::read);
    }

    private static String read(String name) {
        if (name == null || !name.matches("[a-z0-9-]+")) {
            throw new IllegalArgumentException("Invalid prompt name: " + name);
        }
        String path = "/prompts/" + name + ".txt";
        try (InputStream stream = PromptLibrary.class.getResourceAsStream(path)) {
            if (stream == null) {
                throw new IllegalStateException("Prompt file not found on classpath: " + path);
            }
            String text = new String(stream.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("\r\n", "\n");
            if (text.isBlank()) {
                throw new IllegalStateException("Prompt file is empty: " + path);
            }
            return text;
        } catch (IOException exception) {
            throw new IllegalStateException("Cannot read prompt file: " + path, exception);
        }
    }
}
