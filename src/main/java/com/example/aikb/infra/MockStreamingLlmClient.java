package com.example.aikb.infra;

import java.util.List;
import java.util.function.Consumer;

/**
 * 未配置模型 Key 时的流式降级实现：一次性拿到 Mock 结果后整体下发。
 */
public class MockStreamingLlmClient implements StreamingLlmClient {

    private final LlmClient delegate;

    public MockStreamingLlmClient(LlmClient delegate) {
        this.delegate = delegate;
    }

    @Override
    public LlmClient.ChatResult streamChat(String systemPrompt, List<LlmClient.ChatMessage> history,
                                           String userPrompt, Consumer<String> onDelta) {
        LlmClient.ChatResult result = delegate.chat(systemPrompt, history, userPrompt);
        onDelta.accept(result.answer());
        return result;
    }
}
