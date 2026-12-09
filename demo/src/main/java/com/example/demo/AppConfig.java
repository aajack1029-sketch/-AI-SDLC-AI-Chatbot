package com.example.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.qdrant.client.QdrantClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.qdrant.QdrantVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class AppConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper().findAndRegisterModules();
    }

    @Bean
    public RestClient.Builder restClientBuilder() {
        return RestClient.builder();
    }

    @Bean
    public ChatMemory chatMemory() {
        return MessageWindowChatMemory.builder()
                .maxMessages(10)
                .build();
    }

    @Bean("knowledgeDocsVectorStore")
    public VectorStore knowledgeDocsVectorStore(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            @Value("${app.qdrant.knowledge-docs-collection:department_knowledge_docs_gemini_embedding_001}")
            String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.initialize-schema:true}") boolean initializeSchema) {
        return QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(initializeSchema)
                .build();
    }

    @Bean("dailyReportsVectorStore")
    public VectorStore dailyReportsVectorStore(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            @Value("${app.qdrant.daily-reports-collection:${QDRANT_COLLECTION:department_daily_reports_gemini_embedding_001}}")
            String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.initialize-schema:true}") boolean initializeSchema) {
        return QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(initializeSchema)
                .build();
    }

    @Bean("handoverTaskVectorStore")
    public VectorStore handoverTaskVectorStore(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            @Value("${app.qdrant.handover-tasks-collection:${QDRANT_HANDOVER_TASKS_COLLECTION:handover_task_projection}}")
            String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.initialize-schema:true}") boolean initializeSchema) {
        return QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(initializeSchema)
                .build();
    }

    @Bean("githubEventsVectorStore")
    public VectorStore githubEventsVectorStore(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            @Value("${app.qdrant.github-events-collection:github_sdlc_events}") String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.initialize-schema:true}") boolean initializeSchema) {
        return QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(initializeSchema)
                .build();
    }

    @Bean("companyPolicyVectorStore")
    public VectorStore companyPolicyVectorStore(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            @Value("${app.qdrant.company-policy-collection:company_policy}") String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.initialize-schema:true}") boolean initializeSchema) {
        return QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(initializeSchema)
                .build();
    }

    @Bean("onboardingSopVectorStore")
    public VectorStore onboardingSopVectorStore(
            QdrantClient qdrantClient,
            EmbeddingModel embeddingModel,
            @Value("${app.qdrant.onboarding-sop-collection:onboarding_sop}") String collectionName,
            @Value("${spring.ai.vectorstore.qdrant.initialize-schema:true}") boolean initializeSchema) {
        return QdrantVectorStore.builder(qdrantClient, embeddingModel)
                .collectionName(collectionName)
                .initializeSchema(initializeSchema)
                .build();
    }
}
