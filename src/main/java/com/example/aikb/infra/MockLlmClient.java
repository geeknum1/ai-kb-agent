package com.example.aikb.infra;

import java.util.List;

/**
 * 未配置 API Key 时使用的占位客户端，仅用于验证「检索 → 拼 Prompt → 回答」链路。
 */
public class MockLlmClient implements LlmClient {

    @Override
    public boolean isMock() {
        return true;
    }

    @Override
    public ChatResult chat(String systemPrompt, List<ChatMessage> history, String userPrompt) {
        String excerpt = userPrompt;
        int idx = userPrompt.indexOf("资料：");
        if (idx >= 0) {
            excerpt = userPrompt.substring(idx);
        }
        if (excerpt.length() > 500) {
            excerpt = excerpt.substring(0, 500) + "\n...(已截断)";
        }
        String answer = "【Mock 模式】未配置 ai.api-key，以下是本次检索到的资料，用于验证链路：\n" + excerpt;
        return new ChatResult(answer, 0, 0);
    }
}
