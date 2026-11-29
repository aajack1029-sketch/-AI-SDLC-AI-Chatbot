package com.example.demo.onboarding;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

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
        List<Map<String, String>> entries = objectMapper.readValue(json, new TypeReference<>() {});
        int created = 0;
        for (Map<String, String> entry : entries) {
            String email = entry.get("email");
            String startDate = entry.get("start_date");
            if (email == null || email.isBlank() || startDate == null || startDate.isBlank()) {
                log.warn("略過不完整的新人到職資料：{}", entry);
                continue;
            }
            boolean existed = repository.findProfile(email).isPresent();
            repository.createProfileIfAbsent(email, LocalDate.parse(startDate), entry.get("mentor"));
            if (!existed) {
                created++;
            }
        }
        return created;
    }
}
