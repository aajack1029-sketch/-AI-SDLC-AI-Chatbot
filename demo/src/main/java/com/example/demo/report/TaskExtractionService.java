package com.example.demo.report;

import com.example.demo.PromptLibrary;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 用 Gemini 把一份日報拆成「任務清單」(進度 %、優先度、是否卡關)。 */
@Service
public class TaskExtractionService {

    /** Gemini 結構化輸出的單一任務。欄位刻意寬鬆，之後再由 toStructuredTasks 驗證與修正。 */
    public record TaskExtraction(
            String taskName,
            Integer progressPercent,
            TaskPriority priority,
            Boolean blocked,
            String blockerNote) {
    }

    /** Gemini 結構化輸出的根物件。 */
    public record TaskExtractionResult(List<TaskExtraction> tasks) {
    }

    static final String SYSTEM_PROMPT = PromptLibrary.load("task-extraction-file");

    static final String TEXT_SYSTEM_PROMPT = PromptLibrary.load("task-extraction-text");

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TaskExtractionService(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    /** 對一筆 mock 日報 (mock_daily_reports.json 的一個物件) 抽取任務。 */
    public List<StructuredTask> extract(Map<String, Object> report) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("project", report.get("project"));
        input.put("tasks_completed", report.get("tasks_completed"));
        input.put("issues_and_blockers", report.get("issues_and_blockers"));
        input.put("tomorrow_plan", report.get("tomorrow_plan"));

        String userText;
        try {
            userText = objectMapper.writeValueAsString(input);
        } catch (Exception exception) {
            throw new IllegalStateException("無法序列化日報內容", exception);
        }

        return call(SYSTEM_PROMPT, userText);
    }

    /** 對使用者在聊天視窗貼上的自由文字日報抽取任務。 */
    public List<StructuredTask> extractFromText(String rawText) {
        return call(TEXT_SYSTEM_PROMPT, rawText);
    }

    private List<StructuredTask> call(String systemPrompt, String userText) {
        TaskExtractionResult result = chatClient.prompt()
                .system(systemPrompt)
                .user(userText)
                .call()
                .entity(TaskExtractionResult.class);
        if (result == null || result.tasks() == null) {
            throw new IllegalStateException("Gemini 沒有回傳任務清單");
        }
        return toStructuredTasks(result.tasks());
    }

    /** 驗證並修正 LLM 輸出：丟掉空白任務名、進度限制在 0-100、缺少的欄位給預設值。 */
    static List<StructuredTask> toStructuredTasks(List<TaskExtraction> extracted) {
        List<StructuredTask> tasks = new ArrayList<>();
        for (TaskExtraction item : extracted) {
            if (item == null || item.taskName() == null || item.taskName().isBlank()) {
                continue;
            }
            int progress = item.progressPercent() == null
                    ? 0
                    : Math.max(0, Math.min(100, item.progressPercent()));
            boolean blocked = Boolean.TRUE.equals(item.blocked());
            tasks.add(new StructuredTask(
                    item.taskName(),
                    progress,
                    item.priority(),
                    blocked,
                    blocked ? item.blockerNote() : null));
        }
        return tasks;
    }
}
