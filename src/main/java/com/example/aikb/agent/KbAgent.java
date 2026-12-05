package com.example.aikb.agent;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.TokenStream;
import dev.langchain4j.service.UserMessage;

public interface KbAgent {

    Result<String> chat(@MemoryId String memoryId, @UserMessage String message);

    /** 流式对话：工具执行阶段结束后，最终回答按 token 逐段回调。 */
    TokenStream chatStream(@MemoryId String memoryId, @UserMessage String message);
}
