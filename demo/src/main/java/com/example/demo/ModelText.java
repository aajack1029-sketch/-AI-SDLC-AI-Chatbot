package com.example.demo;

import java.util.List;

import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

/**
 * 取出模型回應的完整文字 (Step 5h-3)。
 *
 * <p>Spring AI 的 {@code ChatClient...content()} 只讀第一個 Generation。Gemini 會把一次回答拆成多個
 * part，Spring AI 又把每個 part 變成一個 Generation，所以 {@code content()} 只會拿到第一段，
 * 結果就是回答在中途被截斷，而結束原因仍是 STOP、token 用量也正常。這裡把所有 Generation 的文字依序接起來。
 */
public final class ModelText {

    private ModelText() {
    }

    /** 依序串接所有 Generation 的文字；沒有任何文字時回傳 null (與 content() 行為一致)。 */
    public static String join(ChatResponse chatResponse) {
        if (chatResponse == null) {
            return null;
        }
        List<Generation> results = chatResponse.getResults();
        if (results == null || results.isEmpty()) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        boolean found = false;
        for (Generation generation : results) {
            if (generation == null || generation.getOutput() == null || generation.getOutput().getText() == null) {
                continue;
            }
            text.append(generation.getOutput().getText());
            found = true;
        }
        return found ? text.toString() : null;
    }
}
