package com.example.demo;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import static org.assertj.core.api.Assertions.assertThat;

class ModelTextTests {

    private static Generation generation(String text) {
        return new Generation(AssistantMessage.builder().content(text).build());
    }

    @Test
    void joinsEverySegmentInOrderSoTheAnswerIsNotCutAfterTheFirstPart() {
        ChatResponse response = new ChatResponse(List.of(
                generation("根據同仁日報，"), generation("陳大明遇到網路問題。"), generation("\n\n來源：REP-1")));

        assertThat(ModelText.join(response)).isEqualTo("根據同仁日報，陳大明遇到網路問題。\n\n來源：REP-1");
    }

    @Test
    void singleSegmentIsReturnedUnchanged() {
        assertThat(ModelText.join(new ChatResponse(List.of(generation("完整回答。"))))).isEqualTo("完整回答。");
    }

    @Test
    void nothingToJoinReturnsNull() {
        assertThat(ModelText.join(null)).isNull();
        assertThat(ModelText.join(new ChatResponse(List.of()))).isNull();
    }
}
