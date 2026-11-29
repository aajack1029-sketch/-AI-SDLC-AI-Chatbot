package com.example.demo.actions;

import java.util.List;

/**
 * 需要使用者確認的動作卡片 (HITL, Step 4d)。後端只描述「要做什麼」，真正的執行仍要等使用者確認；
 * 前端把 confirmMessage / cancelMessage 當成使用者的聊天訊息送出，走和打字相同的確認流程。
 */
public record ActionCard(String type, String title, List<Field> fields, String expiresAt,
                         String confirmLabel, String confirmMessage,
                         String cancelLabel, String cancelMessage) {

    public record Field(String label, String value) {}

    public ActionCard {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }
}
