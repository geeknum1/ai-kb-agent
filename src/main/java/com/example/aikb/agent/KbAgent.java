package com.example.aikb.agent;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.UserMessage;

public interface KbAgent {

    Result<String> chat(@MemoryId String memoryId, @UserMessage String message);
}
