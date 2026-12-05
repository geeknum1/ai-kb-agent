package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record KnowledgeBaseRequest(
        @NotBlank(message = "不能为空") @Size(max = 128, message = "长度不能超过 128") String name,
        @Size(max = 512, message = "长度不能超过 512") String description) {
}
