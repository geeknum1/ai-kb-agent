package com.example.aikb.model.dto;

import jakarta.validation.constraints.NotNull;

public record AppStatusRequest(@NotNull(message = "不能为空") Boolean enabled) {
}
