package com.example.demo.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class TeamRosterConsistencyTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private List<Map<String, Object>> read(String resource) throws Exception {
        try (InputStream input = getClass().getResourceAsStream("/Data/" + resource)) {
            return MAPPER.readValue(input, new TypeReference<>() {});
        }
    }

    private static Map<String, Map<String, Object>> byUid(List<Map<String, Object>> people) {
        return people.stream()
                .filter(person -> person.get("firebase_uid") instanceof String)
                .collect(Collectors.toMap(person -> (String) person.get("firebase_uid"), Function.identity()));
    }

    @Test
    void identitiesProjectsAndModulesAreAlignedAcrossRosterFilesAndReports() throws Exception {
        List<Map<String, Object>> authors = read("user_authors.json");
        Map<String, Map<String, Object>> peopleByUid = byUid(authors);
        List<Map<String, Object>> mentors = read("mentors.json");
        List<Map<String, Object>> modules = read("mentor_modules.json");
        List<Map<String, Object>> onboarding = read("onboarding_profiles.json");
        List<Map<String, Object>> reports = read("simulated_company_reports.json");

        assertThat(mentors).hasSize(5);
        Set<String> developerUids = authors.stream()
                .filter(person -> "DEVELOPER".equals(person.get("role")))
                .map(person -> (String) person.get("firebase_uid"))
                .collect(Collectors.toSet());
        assertThat(mentors).extracting(person -> (String) person.get("firebase_uid"))
                .containsExactlyInAnyOrderElementsOf(developerUids);
        assertThat(mentors).allSatisfy(mentor -> {
            Map<String, Object> person = peopleByUid.get(mentor.get("firebase_uid"));
            assertThat(person).isNotNull();
            assertThat(mentor.get("email")).isEqualTo(person.get("email"));
            assertThat(mentor.get("author")).isEqualTo(person.get("author"));
            assertThat(mentor.get("project_ids")).isEqualTo(person.get("project_ids"));
            assertThat(mentor.get("modules")).isEqualTo(person.get("modules"));
        });

        for (Map<String, Object> module : modules) {
            List<String> owners = (List<String>) module.get("owners");
            List<String> ownerUids = (List<String>) module.get("owner_uids");
            assertThat(ownerUids).hasSameSizeAs(owners);
            for (int index = 0; index < owners.size(); index++) {
                Map<String, Object> owner = peopleByUid.get(ownerUids.get(index));
                assertThat(owner).isNotNull();
                assertThat(owner.get("author")).isEqualTo(owners.get(index));
                assertThat((List<String>) owner.get("modules")).contains((String) module.get("module"));
                assertThat((List<String>) owner.get("project_ids"))
                        .containsAll((List<String>) module.get("project_ids"));
            }
        }
        Set<String> rosterModules = authors.stream()
                .filter(person -> "DEVELOPER".equals(person.get("role")))
                .flatMap(person -> ((List<String>) person.get("modules")).stream())
                .collect(Collectors.toSet());
        assertThat(modules).extracting(module -> (String) module.get("module"))
                .containsExactlyInAnyOrderElementsOf(rosterModules);

        assertThat(onboarding).hasSize(1);
        for (Map<String, Object> profile : onboarding) {
            Map<String, Object> person = peopleByUid.get(profile.get("firebase_uid"));
            assertThat(person).isNotNull();
            assertThat(profile.get("email")).isEqualTo(person.get("email"));
            assertThat(profile.get("author")).isEqualTo(person.get("author"));
            assertThat(profile.get("project_ids")).isEqualTo(person.get("project_ids"));
            assertThat(profile.get("modules")).isEqualTo(person.get("modules"));
            for (String mentor : (List<String>) profile.get("mentors")) {
                assertThat(mentors).anySatisfy(entry -> assertThat(entry.get("author")).isEqualTo(mentor));
            }
        }

        for (Map<String, Object> report : reports) {
            Map<String, Object> person = peopleByUid.get(report.get("author_uid"));
            assertThat(person).isNotNull();
            assertThat(report.get("author")).isEqualTo(person.get("author"));
            assertThat((List<String>) person.get("project_ids")).contains((String) report.get("project_id"));
            Map<String, Object> profile = onboarding.stream()
                    .filter(entry -> entry.get("firebase_uid").equals(report.get("author_uid")))
                    .findFirst().orElse(null);
            if (profile != null) {
                assertThat(!LocalDate.parse((String) report.get("date"))
                        .isBefore(LocalDate.parse((String) profile.get("start_date")))).isTrue();
            }
        }
    }
}
