package com.example.aikb.memory;

import com.example.aikb.infra.LlmClient;

import java.util.List;

public interface ChatMemoryStore {

    Snapshot snapshot(String sessionId);

    void append(String sessionId, String question, String answer);

    void clear(String sessionId);

    record Snapshot(List<LlmClient.ChatMessage> messages, String summary) {
    }
}
