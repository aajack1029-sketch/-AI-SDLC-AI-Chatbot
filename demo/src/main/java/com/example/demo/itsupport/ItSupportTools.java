package com.example.demo.itsupport;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 建立 IT 支援工單的動作 (Step 3c)。這是會「寫入」的動作，所以沒有明確確認一律不建立。
 * 聊天流程由 {@link ItTicketHandler} 先把草稿給使用者看、等到「確認建立」才以 userConfirmed=true 呼叫；
 * 這個工具刻意不交給 LLM 自行決定何時呼叫。
 */
@Component
public class ItSupportTools {

    public static final int MAX_SUMMARY_LENGTH = 500;

    private final ItTicketRepository repository;
    private final Clock clock;

    @Autowired
    public ItSupportTools(ItTicketRepository repository) {
        this(repository, Clock.systemDefaultZone());
    }

    ItSupportTools(ItTicketRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** @return 建立後的工單；未確認或資料不完整時回傳 null。 */
    @Tool(description = """
            建立 IT 支援工單。只有使用者明確確認後才可呼叫；詢問、建議或未確認的要求不得視為確認。
            """)
    public ItTicketRepository.Ticket createItSupportTicket(
            @ToolParam(description = "使用者是否已明確確認建立工單；未確認時必須為 false") boolean userConfirmed,
            @ToolParam(description = "申請人的登入 email") String requesterEmail,
            @ToolParam(description = "問題分類") String category,
            @ToolParam(description = "問題描述") String summary) {
        if (!userConfirmed || !StringUtils.hasText(requesterEmail)
                || !StringUtils.hasText(summary) || summary.trim().length() > MAX_SUMMARY_LENGTH) {
            return null;
        }
        return repository.create(requesterEmail,
                StringUtils.hasText(category) ? category.trim() : "其他",
                summary.trim(), LocalDateTime.now(clock));
    }
}
