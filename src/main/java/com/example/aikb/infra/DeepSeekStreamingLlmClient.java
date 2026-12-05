package com.example.aikb.infra;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 基于 JDK HttpClient 的 DeepSeek 流式客户端，解析上游 SSE 并按增量回调。
 */
@Slf4j
public class DeepSeekStreamingLlmClient implements StreamingLlmClient {

    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public DeepSeekStreamingLlmClient(AiProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.max(5, properties.getTimeoutSeconds())))
                .build();
    }

    @Override
    public LlmClient.ChatResult streamChat(String systemPrompt, List<LlmClient.ChatMessage> history,
                                           String userPrompt, Consumer<String> onDelta) {
        String url = trimTrailingSlash(properties.getBaseUrl()) + "/chat/completions";
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("model", properties.getChatModel());
            body.put("stream", true);
            body.put("temperature", 0.2D);

            ArrayNode messages = body.putArray("messages");
            messages.addObject().put("role", "system").put("content", systemPrompt);
            if (history != null) {
                for (LlmClient.ChatMessage message : history) {
                    if (message.content() == null || message.content().isBlank()) {
                        continue;
                    }
                    String role = "assistant".equals(message.role()) ? "assistant" : "user";
                    messages.addObject().put("role", role).put("content", message.content());
                }
            }
            messages.addObject().put("role", "user").put("content", userPrompt);

            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(Math.max(5, properties.getTimeoutSeconds())))
                    .header("Authorization", "Bearer " + properties.getApiKey())
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "text/event-stream")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            objectMapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();

            HttpResponse<Stream<String>> response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());
            if (response.statusCode() != 200) {
                String errorBody = "";
                try (Stream<String> lines = response.body()) {
                    errorBody = lines.limit(8).collect(Collectors.joining(" "));
                }
                throw new BizException(502, "大模型流式调用失败（HTTP " + response.statusCode() + "）："
                        + abbreviate(errorBody, 200));
            }

            StringBuilder answer = new StringBuilder();
            try (Stream<String> lines = response.body()) {
                for (String line : (Iterable<String>) lines::iterator) {
                    if (line == null) {
                        continue;
                    }
                    if (!line.startsWith("data:")) {
                        continue;
                    }
                    String data = line.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) {
                        continue;
                    }
                    JsonNode node = objectMapper.readTree(data);
                    String delta = node.path("choices").path(0).path("delta").path("content").asText("");
                    if (!delta.isEmpty()) {
                        answer.append(delta);
                        onDelta.accept(delta);
                    }
                }
            }
            return new LlmClient.ChatResult(answer.toString(), 0, 0);
        } catch (BizException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(504, "大模型流式调用被中断");
        } catch (Exception e) {
            log.warn("流式调用异常：{}", e.getMessage());
            throw new BizException(502, "大模型流式调用失败：" + e.getMessage());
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
