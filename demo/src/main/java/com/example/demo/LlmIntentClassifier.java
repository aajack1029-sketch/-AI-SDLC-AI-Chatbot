package com.example.demo;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

@Service
public class LlmIntentClassifier implements IntentClassifier {

    private static final String CLASSIFICATION_PROMPT = PromptLibrary.load("intent-classification");

    private final ChatClient chatClient;

    public LlmIntentClassifier(ChatClient.Builder chatClientBuilder) {
        this.chatClient = chatClientBuilder.build();
    }

    @Override
    public List<IntentCategory> classify(String userQuery) {
        RequestMetrics.count("gemini.intent");
        String result = chatClient.prompt()
                .system(CLASSIFICATION_PROMPT)
                .user(userQuery)
                .call()
                .content();
        return parseCategories(result);
    }

    static List<IntentCategory> parseCategories(String result) {
        if (!StringUtils.hasText(result)) {
            throw new IllegalStateException("Intent classifier returned empty categories");
        }

        try {
            List<IntentCategory> categories = Arrays.stream(result.split(","))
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
            return categories;
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Intent classifier returned unsupported or incompatible categories", exception);
        }
    }
}
