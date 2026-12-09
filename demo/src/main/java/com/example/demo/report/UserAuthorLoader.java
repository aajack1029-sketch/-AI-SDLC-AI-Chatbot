package com.example.demo.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.util.Set;

/** 啟動時把 Data/user_authors.json (登入帳號 → 作者姓名) 匯入 SQL；檔案不存在則略過。 */
@Slf4j
@Component
public class UserAuthorLoader implements CommandLineRunner {

    private final UserAuthorRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public UserAuthorLoader(UserAuthorRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(String... args) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/Data/user_authors.json")) {
            if (in == null) {
                log.info("沒有 /Data/user_authors.json，略過登入帳號與作者的對應匯入");
                return;
            }
            int count = load(in);
            log.info("已匯入 {} 筆登入帳號與作者姓名的對應", count);
        }
    }

    int load(InputStream json) throws Exception {
        JsonNode entries = objectMapper.readTree(json);
        if (entries == null || !entries.isArray()) {
            throw new IllegalStateException("user_authors.json must be a JSON array");
        }
        int count = 0;
        for (JsonNode entry : entries) {
            String email = text(entry, "email");
            String author = text(entry, "author");
            String uid = text(entry, "firebase_uid");
            String role = text(entry, "role");
            if (email == null || email.isBlank()) {
                log.warn("略過缺少 email 的帳號資料：{}", entry);
                continue;
            }
            if ("ADMIN".equals(role) && (author == null || author.isBlank())) {
                log.info("管理員帳號 {} 不建立日報作者對應", email);
                continue;
            }
            if (author == null || author.isBlank()) {
                log.warn("略過缺少 author 的帳號對應：{}", email);
                continue;
            }
            if (role != null && !role.isBlank() && !Set.of("DEVELOPER", "MANAGER", "ADMIN").contains(role)) {
                log.warn("略過角色不支援的帳號對應：{} ({})", email, role);
                continue;
            }
            if (role != null && !role.isBlank() && (uid == null || uid.isBlank())) {
                log.warn("略過缺少 Firebase UID 的帳號對應：{}", email);
                continue;
            }
            repository.save(email, author, uid);
            count++;
        }
        return count;
    }

    private static String text(JsonNode entry, String field) {
        JsonNode value = entry.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
