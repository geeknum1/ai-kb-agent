package com.example.aikb.model.dto;

import java.time.LocalDateTime;
import java.util.Map;

public record AppVersionVO(Integer version, String systemPrompt, Map<String, String> promptVariables,
                           String createdBy, LocalDateTime createTime) {
}
