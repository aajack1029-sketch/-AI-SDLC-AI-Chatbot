package com.example.demo;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PromptLibraryTests {

    /** 每個提示詞檔案與程式端代入的 %s 數量；兩邊不一致會在執行時才出錯，所以用測試把關。 */
    private static final Map<String, Integer> PLACEHOLDERS = Map.ofEntries(
            Map.entry("handover-tool-guidance", 0),
            Map.entry("general-chat-system", 2),
            Map.entry("rag-instructions", 0),
            Map.entry("onboarding-instructions", 0),
            Map.entry("github-filtered-instructions", 0),
            Map.entry("rerank-system", 0),
            Map.entry("rerank-user", 2),
            Map.entry("answer-system", 3),
            Map.entry("answer-user", 2),
            Map.entry("intent-classification", 0),
            Map.entry("report-extraction", 1),
            Map.entry("task-extraction-file", 0),
            Map.entry("task-extraction-text", 0),
            Map.entry("handover-advice", 0));

    @Test
    void everyPromptFileLoadsWithTheExpectedNumberOfPlaceholders() {
        PLACEHOLDERS.forEach((name, expected) -> {
            String text = PromptLibrary.load(name);
            assertThat(text).as(name).isNotBlank().doesNotContain("\r");
            assertThat(text.split("%s", -1).length - 1).as(name + " %s 數量").isEqualTo(expected);
            assertThat(text.replace("%s", "")).as(name + " 不可有其他 %").doesNotContain("%");
        });
    }

    @Test
    void formattedPromptsKeepTheirKeyRules() {
        assertThat(PromptLibrary.load("answer-system").formatted("DEVELOPER", "INSTR", "GUIDE"))
                .contains("DEVELOPER", "INSTR", "GUIDE", "禁止捏造", "不可信資料");
        assertThat(PromptLibrary.load("intent-classification"))
                .contains("ENVIRONMENT_DOC", "HANDOVER_SUMMARY", "GENERAL_CHAT",
                        "JSON 字串陣列", "輸入：小王請假了", "輸出：ALERT_LIST",
                        "模組負責人是誰", "輸出：ONBOARDING_FLOW",
                        "平均處理時間是多少", "屬於 DAILY_STATUS（數字出自日報內容）",
                        "卡在哪裡、卡關原因或在等什麼，是查日報內容", "不代表是新人導引或環境文件",
                        "資料清洗任務卡在哪裡", "設定新進同仁帳號權限");
        assertThat(PromptLibrary.load("rerank-system"))
                .contains("0 到 10 分", "8 分以上", "日期不在明確要求的區間內時，最高 2 分");
        assertThat(PromptLibrary.load("handover-tool-guidance")).contains("proposeHandoverIssue");
    }

    @Test
    void rejectsMissingFilesAndUnsafeNames() {
        assertThatThrownBy(() -> PromptLibrary.load("no-such-prompt"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Prompt file not found");
        assertThatThrownBy(() -> PromptLibrary.load("../application"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
