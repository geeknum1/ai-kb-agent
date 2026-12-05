package com.example.aikb.rag;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 调用 OpenAI 兼容的 Embedding 接口，适合接入通义、智谱、SiliconFlow 等服务。
 */
public class OpenAiEmbeddingClient implements EmbeddingClient {

    private final AiProperties.Embedding config;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public OpenAiEmbeddingClient(AiProperties.Embedding config, ObjectMapper objectMapper) {
        this.config = config;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(30_000);
        factory.setReadTimeout(30_000);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public int dimension() {
        return config.getDimension();
    }

    @Override
    public float[] embed(String text) {
        if (config.getBaseUrl() == null || config.getBaseUrl().isBlank()) {
            throw new BizException(500, "未配置 ai.embedding.base-url，无法调用 Embedding 接口");
        }
        String base = config.getBaseUrl().endsWith("/")
                ? config.getBaseUrl().substring(0, config.getBaseUrl().length() - 1)
                : config.getBaseUrl();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.getModel());
        body.put("input", text);
        try {
            String raw = restClient.post()
                    .uri(base + "/embeddings")
                    .header("Authorization", "Bearer " + config.getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            JsonNode array = objectMapper.readTree(raw).path("data").path(0).path("embedding");
            if (!array.isArray() || array.isEmpty()) {
                throw new BizException(502, "Embedding 接口返回为空");
            }
            float[] vector = new float[array.size()];
            for (int i = 0; i < array.size(); i++) {
                vector[i] = (float) array.get(i).asDouble();
            }
            return vector;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(502, "Embedding 调用失败：" + e.getMessage());
        }
    }
}
