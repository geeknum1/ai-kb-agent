package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotNull;

public record ChunkStatusRequest(@NotNull(message = "不能为空") Boolean enabled) {
}
