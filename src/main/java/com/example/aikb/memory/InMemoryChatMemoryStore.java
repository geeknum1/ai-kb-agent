package com.example.aikb.memory;

import com.example.aikb.config.AiProperties;
import com.example.aikb.infra.LlmClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内会话记忆（单机默认）。多实例部署时用 app.state.store=redis 切换。
 */
@Component
@ConditionalOnProperty(name = "app.state.store", havingValue = "memory", matchIfMissing = true)
public class InMemoryChatMemoryStore extends AbstractChatMemoryStore {

    private final Map<String, StoredMemory> sessions = new ConcurrentHashMap<>();

    public InMemoryChatMemoryStore(LlmClient llmClient, AiProperties aiProperties) {
        super(llmClient, aiProperties);
    }

    @Override
    protected StoredMemory load(String sessionId) {
        return sessions.computeIfAbsent(normalizeSessionId(sessionId), key -> new StoredMemory());
    }

    @Override
    protected void save(String sessionId, StoredMemory memory) {
        // 进程内直接持有对象引用，无需额外持久化
    }

    @Override
    protected void remove(String sessionId) {
        sessions.remove(normalizeSessionId(sessionId));
    }
}
