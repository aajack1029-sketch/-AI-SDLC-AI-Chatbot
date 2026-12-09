package com.example.demo.report;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;

/** Loads idempotent, project-scoped delegation records used by the local demo. */
@Slf4j
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class HandoverDelegationLoader implements CommandLineRunner {

    private record Entry(
            @JsonProperty("delegator_author") String delegatorAuthor,
            @JsonProperty("delegate_uid") String delegateUid,
            @JsonProperty("project_id") String projectId,
            @JsonProperty("start_date") String startDate,
            @JsonProperty("end_date") String endDate,
            String status) {}

    private final HandoverDelegationRepository repository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public HandoverDelegationLoader(HandoverDelegationRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(String... args) throws Exception {
        try (InputStream input = getClass().getResourceAsStream("/Data/handover_delegations.json")) {
            if (input == null) {
                throw new IllegalStateException("找不到 /Data/handover_delegations.json");
            }
            List<Entry> entries = objectMapper.readValue(input, new TypeReference<>() {});
            int inserted = 0;
            for (Entry entry : entries) {
                HandoverDelegationRepository.InitialDelegation delegation =
                        new HandoverDelegationRepository.InitialDelegation(
                                entry.delegatorAuthor(),
                                entry.delegateUid(),
                                entry.projectId(),
                                LocalDate.parse(entry.startDate()),
                                LocalDate.parse(entry.endDate()),
                                entry.status());
                if (repository.createIfAbsent(delegation)) {
                    inserted++;
                }
            }
            log.info("已載入 {} 筆初始代理授權", inserted);
        }
    }
}
