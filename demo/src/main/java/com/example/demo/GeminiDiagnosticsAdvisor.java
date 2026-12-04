package com.example.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.core.Ordered;

/**
 * 記錄每次 Gemini 回應的「結束原因」與 token 用量 (Step 5h 診斷回答被截斷的問題)。
 *
 * <p>正常結束的結束原因是 STOP；若是 MAX_TOKENS、SAFETY 或其他，就代表回答不是模型自然寫完的，
 * 這時會用 WARN 記到後端日誌。評測模式 ({@code app.eval.metrics-enabled=true}) 下，結束原因與 token 數
 * 也會一併放進 X-Eval-Metrics，讓評測報告統計。此類別只讀取回應，任何例外都不會影響聊天。
 */
public class GeminiDiagnosticsAdvisor implements CallAdvisor {

    private static final Logger LOG = LoggerFactory.getLogger(GeminiDiagnosticsAdvisor.class);

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        ChatClientResponse response = chain.nextCall(request);
        try {
            inspect(response == null ? null : response.chatResponse());
        } catch (RuntimeException exception) {
            LOG.debug("無法讀取 Gemini 回應診斷資訊", exception);
        }
        return response;
    }

    static void inspect(ChatResponse chatResponse) {
        if (chatResponse == null) {
            return;
        }
        String finishReason = null;
        int textLength = 0;
        int generations = chatResponse.getResults() == null ? 0 : chatResponse.getResults().size();
        String fullText = ModelText.join(chatResponse);
        int fullLength = fullText == null ? 0 : fullText.length();
        if (chatResponse.getResult() != null) {
            if (chatResponse.getResult().getMetadata() != null) {
                finishReason = chatResponse.getResult().getMetadata().getFinishReason();
            }
            if (chatResponse.getResult().getOutput() != null && chatResponse.getResult().getOutput().getText() != null) {
                textLength = chatResponse.getResult().getOutput().getText().length();
            }
        }
        Integer promptTokens = null;
        Integer completionTokens = null;
        Integer totalTokens = null;
        if (chatResponse.getMetadata() != null && chatResponse.getMetadata().getUsage() != null) {
            var usage = chatResponse.getMetadata().getUsage();
            promptTokens = usage.getPromptTokens();
            completionTokens = usage.getCompletionTokens();
            totalTokens = usage.getTotalTokens();
        }
        String reason = finishReason == null || finishReason.isBlank() ? "UNKNOWN" : finishReason.toUpperCase();

        RequestMetrics.count("finish." + reason);
        RequestMetrics.add("tokens.prompt", promptTokens);
        RequestMetrics.add("tokens.completion", completionTokens);
        RequestMetrics.add("tokens.total", totalTokens);
        // 多個 Generation 代表回答被拆成多段；first/all 字數不同就是 content() 會截斷的證據
        RequestMetrics.add("generations", generations);
        RequestMetrics.add("chars.first", textLength);
        RequestMetrics.add("chars.all", fullLength);
        if (fullLength > textLength) {
            LOG.warn("Gemini 回應被拆成 {} 段：第一段 {} 字，全部 {} 字（只讀第一段會截斷回答）",
                    generations, textLength, fullLength);
        }

        if ("STOP".equals(reason)) {
            LOG.debug("Gemini 回應 finishReason=STOP promptTokens={} completionTokens={} totalTokens={} textLength={}",
                    promptTokens, completionTokens, totalTokens, textLength);
        } else {
            LOG.warn("Gemini 回應不是自然結束：finishReason={} promptTokens={} completionTokens={} totalTokens={} textLength={}",
                    reason, promptTokens, completionTokens, totalTokens, textLength);
        }
    }

    @Override
    public String getName() {
        return "GeminiDiagnosticsAdvisor";
    }

    /** 放在最靠近模型的位置，看到的是模型真正回傳的內容。 */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
