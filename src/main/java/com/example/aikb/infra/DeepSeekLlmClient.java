package com.example.aikb.infra;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容协议的对话客户端（默认对接 DeepSeek）。
 * 负责超时、有限次重试与统一异常转换。
 */
@Slf4j
public class DeepSeekLlmClient implements LlmClient {

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public DeepSeekLlmClient(AiProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMs = Math.max(1, properties.getTimeoutSeconds()) * 1000;
        factory.setConnectTimeout(timeoutMs);
        factory.setReadTimeout(timeoutMs);
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public boolean isMock() {
        return false;
    }

    @Override
    public ChatResult chat(String systemPrompt, List<ChatMessage> history, String userPrompt) {
        String url = trimTrailingSlash(properties.getBaseUrl()) + "/chat/completions";

        List<Map<String, String>> messages = new java.util.ArrayList<>();
        messages.add(Map.of("role", "system", "content", systemPrompt));
        if (history != null) {
            for (ChatMessage message : history) {
                if (message.content() == null || message.content().isBlank()) {
                    continue;
                }
                String role = "assistant".equals(message.role()) ? "assistant" : "user";
                messages.add(Map.of("role", role, "content", message.content()));
            }
        }
        messages.add(Map.of("role", "user", "content", userPrompt));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getChatModel());
        body.put("messages", messages);
        body.put("temperature", 0.2);
        body.put("stream", false);

        BizException lastError = null;
        int maxAttempts = Math.max(1, properties.getMaxRetries() + 1);
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                String raw = restClient.post()
                        .uri(url)
                        .header("Authorization", "Bearer " + properties.getApiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body)
                        .retrieve()
                        .body(String.class);

                JsonNode root = objectMapper.readTree(raw);
                String answer = root.path("choices").path(0).path("message").path("content").asText("");
                if (answer.isBlank()) {
                    throw new BizException(502, "大模型返回内容为空");
                }
                JsonNode usage = root.path("usage");
                return new ChatResult(
                        answer,
                        usage.path("prompt_tokens").asInt(0),
                        usage.path("completion_tokens").asInt(0));
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                if (status == 401 || status == 403) {
                    throw new BizException(502, "大模型鉴权失败，请检查 ai.api-key 是否正确");
                }
                if (status == 400) {
                    throw new BizException(502, "大模型请求参数错误：" + abbreviate(e.getResponseBodyAsString(), 200));
                }
                lastError = new BizException(502, "大模型调用失败（HTTP " + status + "），请稍后重试");
                log.warn("大模型调用失败，第 {}/{} 次，HTTP {}", attempt, maxAttempts, status);
            } catch (BizException e) {
                throw e;
            } catch (Exception e) {
                lastError = new BizException(504, "大模型调用超时或网络异常，请稍后重试");
                log.warn("大模型调用异常，第 {}/{} 次：{}", attempt, maxAttempts, e.getMessage());
            }
            if (attempt < maxAttempts) {
                sleepBackoff(attempt);
            }
        }
        throw lastError == null ? new BizException(502, "大模型调用失败") : lastError;
    }

    private void sleepBackoff(int attempt) {
        try {
            Thread.sleep(500L * attempt);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String trimTrailingSlash(String value) {
        if (value == null) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static String abbreviate(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "...";
    }
}
