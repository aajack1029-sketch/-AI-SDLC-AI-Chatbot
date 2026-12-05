package com.example.demo;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.model.ChatResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class GeminiDiagnosticsAdvisorTests {

    @AfterEach
    void tearDown() {
        RequestMetrics.clear();
    }

    private static ChatResponse responseWith(String finishReason, String text, Integer prompt, Integer completion, Integer total) {
        ChatResponse response = mock(ChatResponse.class, RETURNS_DEEP_STUBS);
        when(response.getResult().getMetadata().getFinishReason()).thenReturn(finishReason);
        when(response.getResult().getOutput().getText()).thenReturn(text);
        when(response.getMetadata().getUsage().getPromptTokens()).thenReturn(prompt);
        when(response.getMetadata().getUsage().getCompletionTokens()).thenReturn(completion);
        when(response.getMetadata().getUsage().getTotalTokens()).thenReturn(total);
        return response;
    }

    @Test
    void recordsFinishReasonAndTokensIntoTheRequestMetrics() {
        RequestMetrics.begin();

        GeminiDiagnosticsAdvisor.inspect(responseWith("max_tokens", "根據林", 1200, 3, 1503));

        assertThat(RequestMetrics.snapshot().counts())
                .containsEntry("finish.MAX_TOKENS", 1)
                .containsEntry("tokens.prompt", 1200)
                .containsEntry("tokens.completion", 3)
                .containsEntry("tokens.total", 1503);
        assertThat(RequestMetrics.snapshot().geminiCalls()).as("診斷資料不算 Gemini 呼叫").isZero();
    }

    @Test
    void normalStopIsRecordedAndMissingValuesAreTolerated() {
        RequestMetrics.begin();

        GeminiDiagnosticsAdvisor.inspect(responseWith(null, null, null, null, null));
        GeminiDiagnosticsAdvisor.inspect(responseWith("STOP", "完整的回答。", 100, 20, 130));

        assertThat(RequestMetrics.snapshot().counts())
                .containsEntry("finish.UNKNOWN", 1).containsEntry("finish.STOP", 1)
                .containsEntry("tokens.completion", 20);
    }

    @Test
    void inspectingNothingDoesNothing() {
        RequestMetrics.begin();

        GeminiDiagnosticsAdvisor.inspect(null);

        assertThat(RequestMetrics.snapshot().counts()).isEmpty();
    }

    @Test
    void advisorReturnsTheModelResponseUnchangedEvenWhenInspectionFails() {
        ChatClientRequest request = mock(ChatClientRequest.class);
        ChatClientResponse modelResponse = mock(ChatClientResponse.class);
        when(modelResponse.chatResponse()).thenThrow(new IllegalStateException("boom"));
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(request)).thenReturn(modelResponse);

        ChatClientResponse result = new GeminiDiagnosticsAdvisor().adviseCall(request, chain);

        assertThat(result).isSameAs(modelResponse);
    }

    @Test
    void advisorReadsTheResponseFromTheChain() {
        RequestMetrics.begin();
        ChatClientRequest request = mock(ChatClientRequest.class);
        ChatResponse chatResponse = responseWith("STOP", "好的。", 10, 2, 12);
        ChatClientResponse modelResponse = mock(ChatClientResponse.class);
        when(modelResponse.chatResponse()).thenReturn(chatResponse);
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(request)).thenReturn(modelResponse);

        new GeminiDiagnosticsAdvisor().adviseCall(request, chain);

        assertThat(RequestMetrics.snapshot().counts()).containsEntry("finish.STOP", 1);
        assertThat(new GeminiDiagnosticsAdvisor().getName()).isEqualTo("GeminiDiagnosticsAdvisor");
        assertThat(new GeminiDiagnosticsAdvisor().getOrder()).isEqualTo(Integer.MAX_VALUE);
    }
}
