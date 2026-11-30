package com.example.demo.admin;

import java.util.List;

/** 後台看到的使用者 (不含 UID、密碼等敏感資料)。時間為 ISO-8601 字串，沒有記錄時為 null。 */
public record AdminUser(String email, List<String> roles, boolean disabled, String createdAt, String lastSignInAt) {

    public AdminUser {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }
}
