package com.example.demo.onboarding;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 啟動時把 Data/onboarding_profiles.json (帳號 → 到職日、Mentor) 匯入 SQL。
 * 只新增尚未存在的帳號，不會覆寫已經開始的新人進度；檔案不存在則略過。
 */
@Slf4j
@Component
public class OnboardingProfileLoader implements CommandLineRunner {

    private final OnboardingRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public OnboardingProfileLoader(OnboardingRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(String... args) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/Data/onboarding_profiles.json")) {
            if (in == null) {
                log.info("沒有 /Data/onboarding_profiles.json，略過新人到職資料匯入");
                return;
            }
            log.info("已新增 {} 筆新人到職資料（已存在的帳號不會被覆寫）", load(in));
        }
    }

    int load(InputStream json) throws Exception {
        JsonNode entries = objectMapper.readTree(json);
        if (entries == null || !entries.isArray()) {
            throw new IllegalStateException("onboarding_profiles.json must be a JSON array");
        }
        int created = 0;
        for (JsonNode entry : entries) {
            String email = text(entry, "email");
            String startDate = text(entry, "start_date");
            String uid = text(entry, "firebase_uid");
            String author = text(entry, "author");
            String mentor = mentorNames(entry);
            if (email == null || email.isBlank() || startDate == null || startDate.isBlank()) {
                log.warn("略過不完整的新人到職資料：{}", entry);
                continue;
            }
            boolean existed = repository.findProfile(email).isPresent();
            repository.createProfileIfAbsent(email, LocalDate.parse(startDate), mentor, uid, author);
            if (!existed) {
                created++;
            }
        }
        return created;
    }

    private static String text(JsonNode entry, String field) {
        JsonNode value = entry.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String mentorNames(JsonNode entry) {
        JsonNode mentors = entry.get("mentors");
        if (mentors != null && mentors.isArray()) {
            List<String> names = new ArrayList<>();
            mentors.forEach(value -> {
                if (value.isTextual() && !value.asText().isBlank()) {
                    names.add(value.asText().trim());
                }
            });
            return names.isEmpty() ? null : String.join("、", names);
        }
        return text(entry, "mentor");
    }
}
