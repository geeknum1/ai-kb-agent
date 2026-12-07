package com.example.aikb.model.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record AppRequest(
        @NotBlank(message = "不能为空") @Size(max = 128, message = "长度不能超过 128") String name,
        @Size(max = 512, message = "长度不能超过 512") String description,
        String systemPrompt,
        Map<String, String> promptVariables,
        @Min(1) @Max(20) Integer topK,
        @DecimalMin("0.0") @DecimalMax("1.0") Double minScore,
        @Min(1) @Max(200) Integer recallTopN,
        Boolean hybridEnabled,
        @DecimalMin("0.0") @DecimalMax("1.0") Double semanticWeight,
        @DecimalMin("0.0") @DecimalMax("1.0") Double lexicalWeight,
        List<Long> kbIds,
        List<String> toolNames,
        @Min(0) Integer dailyRequestLimit,
        @Min(0) Integer dailyTokenLimit) {
}
