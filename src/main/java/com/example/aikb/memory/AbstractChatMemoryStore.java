package com.example.aikb.memory;

import com.example.aikb.config.AiProperties;
import com.example.aikb.infra.LlmClient;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 会话记忆公共逻辑：保留最近轮次，超长时压缩为摘要。
 * 存储介质由子类决定（进程内 / Redis），上层逻辑不感知。
 */
@Slf4j
public abstract class AbstractChatMemoryStore implements ChatMemoryStore {

    protected final LlmClient llmClient;
    protected final AiProperties aiProperties;

    protected AbstractChatMemoryStore(LlmClient llmClient, AiProperties aiProperties) {
        this.llmClient = llmClient;
        this.aiProperties = aiProperties;
    }

    @Override
    public Snapshot snapshot(String sessionId) {
        StoredMemory memory = load(sessionId);
        synchronized (memory) {
            return new Snapshot(new ArrayList<>(memory.messages), memory.summary);
        }
    }

    @Override
    public void append(String sessionId, String question, String answer) {
        StoredMemory memory = load(sessionId);
        List<LlmClient.ChatMessage> overflow = new ArrayList<>();
        synchronized (memory) {
            memory.messages.addLast(new LlmClient.ChatMessage("user", question));
            memory.messages.addLast(new LlmClient.ChatMessage("assistant", answer));
            int maxMessages = Math.max(2, aiProperties.getRag().getMemoryMaxTurns() * 2);
            while (memory.messages.size() > maxMessages) {
                overflow.add(memory.messages.removeFirst());
            }
            if (!overflow.isEmpty() && aiProperties.getRag().isMemorySummaryEnabled() && !llmClient.isMock()) {
                memory.summary = summarize(memory.summary, overflow);
            }
            save(sessionId, memory);
            log.debug("会话 {} 追加一轮对话，保留 {} 条消息，摘要长度 {}", sessionId,
                    memory.messages.size(), memory.summary.length());
        }
    }

    @Override
    public void clear(String sessionId) {
        remove(sessionId);
    }

    protected abstract StoredMemory load(String sessionId);

    protected abstract void save(String sessionId, StoredMemory memory);

    protected abstract void remove(String sessionId);

    protected String normalizeSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return "unknown";
        }
        return sessionId.length() <= 128 ? sessionId : sessionId.substring(0, 128);
    }

    private String summarize(String previousSummary, List<LlmClient.ChatMessage> overflow) {
        StringBuilder content = new StringBuilder();
        if (!previousSummary.isBlank()) {
            content.append("已有摘要：").append(previousSummary).append('\n');
        }
        for (LlmClient.ChatMessage message : overflow) {
            content.append(message.role()).append("：").append(message.content()).append('\n');
        }
        try {
            LlmClient.ChatResult result = llmClient.chat(
                    "你是对话摘要助手。请把下面的历史对话压缩成不超过 150 字的要点，保留用户目标与关键结论。",
                    List.of(), content.toString());
            String summary = result.answer().trim();
            return summary.length() > 300 ? summary.substring(0, 300) : summary;
        } catch (Exception e) {
            log.warn("会话摘要生成失败，退化为丢弃最旧消息：{}", e.getMessage());
            return previousSummary;
        }
    }

    protected static final class StoredMemory {
        final Deque<LlmClient.ChatMessage> messages = new ArrayDeque<>();
        String summary = "";
    }
}
