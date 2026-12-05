package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AskRequest(
        String sessionId,
        @NotBlank(message = "不能为空") @Size(max = 2000, message = "长度不能超过 2000") String question,
        Integer topK,
        Long appId) {
}
