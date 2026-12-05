package com.example.aikb.infra;

import java.util.List;
import java.util.function.Consumer;

public interface StreamingLlmClient {

    /**
     * 流式对话：每收到一段文本就回调 onDelta，返回累计后的完整结果。
     * 返回的 Token 统计可能为 0，由调用方在缺失时估算。
     */
    LlmClient.ChatResult streamChat(String systemPrompt, List<LlmClient.ChatMessage> history,
                                    String userPrompt, Consumer<String> onDelta);
}
