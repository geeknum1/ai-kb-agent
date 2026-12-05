package com.example.aikb.memory;

import com.example.aikb.config.AiProperties;
import com.example.aikb.infra.LlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Redis 会话记忆：多实例共享，按会话键存储最近消息与摘要，默认 7 天过期。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.state.store", havingValue = "redis")
public class RedisChatMemoryStore extends AbstractChatMemoryStore {

    private static final String KEY_PREFIX = "ai:memory:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final long ttlMinutes;

    public RedisChatMemoryStore(LlmClient llmClient, AiProperties aiProperties,
                                StringRedisTemplate redis, ObjectMapper objectMapper,
                                @Value("${app.state.memory-ttl-minutes:10080}") long ttlMinutes) {
        super(llmClient, aiProperties);
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.ttlMinutes = ttlMinutes;
    }

    @Override
    protected StoredMemory load(String sessionId) {
        StoredMemory memory = new StoredMemory();
        try {
            String json = redis.opsForValue().get(key(sessionId));
            if (json == null || json.isBlank()) {
                return memory;
            }
            JsonNode root = objectMapper.readTree(json);
            JsonNode summary = root.get("summary");
            if (summary != null) {
                memory.summary = summary.asText("");
            }
            JsonNode messages = root.get("messages");
            if (messages != null && messages.isArray()) {
                for (JsonNode item : messages) {
                    String role = item.path("role").asText("user");
                    String content = item.path("content").asText("");
                    memory.messages.addLast(new LlmClient.ChatMessage(role, content));
                }
            }
        } catch (Exception e) {
            log.warn("读取 Redis 会话记忆失败，按空会话处理：{}", e.getMessage());
        }
        return memory;
    }

    @Override
    protected void save(String sessionId, StoredMemory memory) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("summary", memory.summary);
        ArrayNode messages = root.putArray("messages");
        for (LlmClient.ChatMessage message : memory.messages) {
            ObjectNode item = messages.addObject();
            item.put("role", message.role());
            item.put("content", message.content());
        }
        try {
            redis.opsForValue().set(key(sessionId), objectMapper.writeValueAsString(root),
                    Duration.ofMinutes(ttlMinutes));
        } catch (Exception e) {
            log.warn("写入 Redis 会话记忆失败：{}", e.getMessage());
        }
    }

    @Override
    protected void remove(String sessionId) {
        redis.delete(key(sessionId));
    }

    private String key(String sessionId) {
        return KEY_PREFIX + normalizeSessionId(sessionId);
    }
}
