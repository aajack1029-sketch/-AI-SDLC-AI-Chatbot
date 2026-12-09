package com.example.demo.onboarding;

import com.example.demo.report.DailyReportSqlRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Mentor 對接：1) 查詢新人被指派的 Mentor；2) 依問題的模組，從歷史日報的任務統計找出最熟悉的同仁。
 * 推薦只用「姓名與相關任務數」，不會回傳任何日報內容。
 */
@Service
public class MentorService {

    static final List<String> VISIBLE_ROLES = List.of("DEVELOPER", "PUBLIC");
    static final int MAX_RECOMMENDATIONS = 3;

    public record Module(String name, List<String> keywords, List<String> owners) {
        public Module {
            keywords = keywords == null ? List.of() : List.copyOf(keywords);
            owners = owners == null ? List.of() : List.copyOf(owners);
        }

        public Module(String name, List<String> keywords) {
            this(name, keywords, List.of());
        }
    }

    public record Recommendation(String author, int taskCount, String contact) {}

    public record Result(List<String> matchedModules, List<Recommendation> recommendations) {}

    public record OwnerContact(String author, String contact) {}

    public record ModuleOwnership(String module, List<OwnerContact> owners) {
        public ModuleOwnership {
            owners = owners == null ? List.of() : List.copyOf(owners);
        }
    }

    private final DailyReportSqlRepository reportRepository;
    private final List<Module> modules;
    private final Map<String, String> contacts;

    @Autowired
    public MentorService(DailyReportSqlRepository reportRepository) {
        this.reportRepository = reportRepository;
        try {
            this.modules = readModules();
            this.contacts = readContacts();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    MentorService(DailyReportSqlRepository reportRepository, List<Module> modules, Map<String, String> contacts) {
        this.reportRepository = reportRepository;
        this.modules = List.copyOf(modules);
        this.contacts = Map.copyOf(contacts);
    }

    public String contactOf(String author) {
        return contacts.getOrDefault(author, "請透過部門聊天頻道聯絡");
    }

    /** Lists configured owners for the named modules, or the full directory when no module is named. */
    public List<ModuleOwnership> moduleOwners(String userQuery) {
        List<Module> matched = detectModules(userQuery);
        List<Module> selected = matched.isEmpty() ? modules : matched;
        return selected.stream()
                .map(module -> new ModuleOwnership(module.name(), module.owners().stream()
                        .map(author -> new OwnerContact(author, contactOf(author)))
                        .toList()))
                .toList();
    }

    /** 問題中提到的模組；模組名稱或任一關鍵字出現在問題中就算命中。 */
    public List<Module> detectModules(String userQuery) {
        if (userQuery == null) {
            return List.of();
        }
        String normalized = userQuery.toLowerCase(Locale.ROOT);
        return modules.stream()
                .filter(module -> normalized.contains(module.name().toLowerCase(Locale.ROOT))
                        || module.keywords().stream()
                                .anyMatch(keyword -> normalized.contains(keyword.toLowerCase(Locale.ROOT))))
                .toList();
    }

    /** @param requesterAuthor 提問者自己的作者姓名 (不會推薦給自己)，可為 null */
    public Result recommend(String userQuery, String requesterAuthor) {
        List<Module> matched = detectModules(userQuery);
        if (matched.isEmpty()) {
            return new Result(List.of(), List.of());
        }
        Set<String> keywords = new LinkedHashSet<>();
        matched.forEach(module -> keywords.addAll(module.keywords()));

        List<Recommendation> recommendations = new ArrayList<>();
        for (DailyReportSqlRepository.AuthorTaskCount count
                : reportRepository.countTasksByKeywords(List.copyOf(keywords), VISIBLE_ROLES)) {
            if (count.author().equals(requesterAuthor)) {
                continue;
            }
            recommendations.add(new Recommendation(count.author(), count.taskCount(), contactOf(count.author())));
            if (recommendations.size() >= MAX_RECOMMENDATIONS) {
                break;
            }
        }
        return new Result(matched.stream().map(Module::name).toList(), List.copyOf(recommendations));
    }

    private List<Module> readModules() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/Data/mentor_modules.json")) {
            if (in == null) {
                return List.of();
            }
            List<Map<String, Object>> entries =
                    new ObjectMapper().readValue(in, new TypeReference<List<Map<String, Object>>>() {});
            return entries.stream().map(entry -> new Module(
                    String.valueOf(entry.get("module")),
                    stringValues(entry.get("keywords")),
                    stringValues(entry.get("owners"))))
                    .toList();
        }
    }

    private static List<String> stringValues(Object value) {
        if (!(value instanceof List<?> values)) {
            return List.of();
        }
        return values.stream().map(String::valueOf).toList();
    }

    private Map<String, String> readContacts() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/Data/mentors.json")) {
            if (in == null) {
                return Map.of();
            }
            JsonNode entries = new ObjectMapper().readTree(in);
            if (entries == null || !entries.isArray()) {
                throw new IOException("mentors.json must be a JSON array");
            }
            Map<String, String> result = new java.util.HashMap<>();
            for (JsonNode entry : entries) {
                JsonNode author = entry.get("author");
                JsonNode contact = entry.get("contact");
                if (author == null || !author.isTextual() || author.asText().isBlank()
                        || contact == null || !contact.isTextual() || contact.asText().isBlank()) {
                    throw new IOException("mentors.json entries must declare author and contact");
                }
                result.put(author.asText(), contact.asText());
            }
            return result;
        }
    }
}
