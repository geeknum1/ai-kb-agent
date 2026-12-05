package com.example.aikb.model.dto;

import java.util.List;

public record AgentChatResponse(
        String requestId,
        String sessionId,
        String answer,
        boolean degraded,
        List<ToolCallView> toolCalls,
        long elapsedMs) {

    public record ToolCallView(String toolName, String label, String args, boolean success,
                               boolean sideEffect, long elapsedMs) {
    }
}
