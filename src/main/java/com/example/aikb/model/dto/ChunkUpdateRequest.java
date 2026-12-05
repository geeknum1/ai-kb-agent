package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChunkUpdateRequest(
        @NotBlank(message = "不能为空") @Size(max = 20000, message = "长度不能超过 20000") String content) {
}
