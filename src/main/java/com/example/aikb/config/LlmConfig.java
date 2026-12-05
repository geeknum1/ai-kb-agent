package com.example.aikb.config;

import com.example.aikb.infra.DeepSeekLlmClient;
import com.example.aikb.infra.DeepSeekStreamingLlmClient;
import com.example.aikb.infra.LlmClient;
import com.example.aikb.infra.MockLlmClient;
import com.example.aikb.infra.MockStreamingLlmClient;
import com.example.aikb.infra.StreamingLlmClient;
import com.example.aikb.rag.EmbeddingClient;
import com.example.aikb.rag.LocalHashEmbeddingClient;
import com.example.aikb.rag.OnnxEmbeddingClient;
import com.example.aikb.rag.OpenAiEmbeddingClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Slf4j
@Configuration
public class LlmConfig {

    @Bean
    public LlmClient llmClient(AiProperties properties, ObjectMapper objectMapper, Environment environment) {
        requireApiKeyInProd(properties, environment);
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            log.warn("未配置 ai.api-key，启用 Mock 对话客户端，仅用于验证检索链路");
            return new MockLlmClient();
        }
        return new DeepSeekLlmClient(properties, objectMapper);
    }

    @Bean
    public StreamingLlmClient streamingLlmClient(AiProperties properties, ObjectMapper objectMapper,
                                                 LlmClient llmClient, Environment environment) {
        requireApiKeyInProd(properties, environment);
        if (properties.getApiKey() == null || properties.getApiKey().isBlank()) {
            return new MockStreamingLlmClient(llmClient);
        }
        return new DeepSeekStreamingLlmClient(properties, objectMapper);
    }

    /**
     * 生产环境禁止以 Mock 模式启动：缺失 Key 时直接快速失败，避免静默降级。
     */
    private static void requireApiKeyInProd(AiProperties properties, Environment environment) {
        if (properties.getApiKey() != null && !properties.getApiKey().isBlank()) {
            return;
        }
        for (String profile : environment.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile)) {
                throw new IllegalStateException(
                        "生产环境必须配置模型 Key：请设置 DEEPSEEK_API_KEY（ai.api-key），禁止以 Mock 模式启动");
            }
        }
    }

    @Bean
    public EmbeddingClient embeddingClient(AiProperties properties, ObjectMapper objectMapper) {
        AiProperties.Embedding embedding = properties.getEmbedding();
        if ("onnx".equalsIgnoreCase(embedding.getMode())) {
            log.info("使用本地 ONNX Embedding 模型：bge-small-zh-v1.5");
            return new OnnxEmbeddingClient();
        }
        if ("openai".equalsIgnoreCase(embedding.getMode())) {
            log.info("使用 OpenAI 兼容 Embedding 接口：{}", embedding.getBaseUrl());
            return new OpenAiEmbeddingClient(embedding, objectMapper);
        }
        log.info("使用本地哈希向量，维度 {}", embedding.getDimension());
        return new LocalHashEmbeddingClient(embedding.getDimension());
    }
}
