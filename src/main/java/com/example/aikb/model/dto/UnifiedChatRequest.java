package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 统一问答入参：mode = auto（默认）/ kb / agent。
 * toolAllow 由网关在鉴权后按应用配置填充，用于限制该应用可调用的业务工具。
 */
public record UnifiedChatRequest(
        String sessionId,
        @NotBlank(message = "不能为空") @Size(max = 2000, message = "长度不能超过 2000") String message,
        Integer topK,
        Long appId,
        String mode,
        List<String> toolAllow) {

    public UnifiedChatRequest withToolAllow(List<String> tools) {
        return new UnifiedChatRequest(sessionId, message, topK, appId, mode, tools);
    }
}
