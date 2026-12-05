package com.example.aikb.infra;

import java.util.List;

public interface LlmClient {

    ChatResult chat(String systemPrompt, List<ChatMessage> history, String userPrompt);

    boolean isMock();

    record ChatMessage(String role, String content) {
    }

    record ChatResult(String answer, int promptTokens, int completionTokens) {
    }
}
