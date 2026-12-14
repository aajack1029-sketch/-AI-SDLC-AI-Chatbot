package com.example.demo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Service
public class LlmIntentClassifier implements IntentClassifier {

    private static final String CLASSIFICATION_PROMPT = PromptLibrary.load("intent-classification");
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private final ChatClient chatClient;

    public LlmIntentClassifier(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    public List<IntentCategory> classify(String userQuery) {
        RequestMetrics.count("gemini.intent");
        // Gemini 可能把很短的標籤也拆成多段（例如 "GENERAL_" + "CHAT"），只讀第一段會變成無效標籤而回 500。
        String result = ModelText.join(chatClient.prompt()
                .system(CLASSIFICATION_PROMPT)
                .user(userQuery)
                .call()
                .chatResponse());
        return parseCategories(result);
    }

    static List<IntentCategory> parseCategories(String result) {
        if (!StringUtils.hasText(result)) {
            throw new IllegalStateException("Intent classifier returned empty categories");
        }

        String output = result.trim();
        List<String> labels;
        if (output.startsWith("[")) {
            try {
                JsonNode root = JSON.readTree(output);
                if (root == null || !root.isArray()) {
                    throw new IllegalArgumentException("Expected a JSON array of intent labels");
                }
                labels = new ArrayList<>(root.size());
                for (JsonNode node : root) {
                    if (!node.isTextual() || !StringUtils.hasText(node.asText())) {
                        throw new IllegalArgumentException(
                                "Intent labels in a JSON array must be non-empty strings");
                    }
                    labels.add(node.asText());
                }
            } catch (JsonProcessingException | IllegalArgumentException exception) {
                throw new IllegalStateException(
                        "Intent classifier returned unsupported or incompatible categories", exception);
            }
        } else {
            labels = Arrays.asList(output.split(",", -1));
        }

        try {
            List<IntentCategory> categories = labels.stream()
                    .map(String::trim)
                    .filter(StringUtils::hasText)
                    .map(category -> IntentCategory.valueOf(category.toUpperCase(Locale.ROOT)))
                    .distinct()
                    .toList();

            if (categories.isEmpty()) {
                throw new IllegalStateException("Intent classifier returned empty categories");
            }
            if (categories.contains(IntentCategory.GENERAL_CHAT) && categories.size() > 1) {
                throw new IllegalArgumentException("GENERAL_CHAT cannot be combined with internal categories");
            }
            if ((categories.contains(IntentCategory.HANDOVER_SUMMARY)
                    || categories.contains(IntentCategory.ONBOARDING_GUIDE)
                    || categories.contains(IntentCategory.ONBOARDING_FLOW)
                    || categories.contains(IntentCategory.ACTION_LOG_SHARE)
                    || categories.contains(IntentCategory.ONBOARDING_START_DATE))
                    && categories.size() > 1) {
                throw new IllegalArgumentException("Exclusive intent categories cannot be combined");
            }
            return categories;
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Intent classifier returned unsupported or incompatible categories", exception);
        }
    }
}
