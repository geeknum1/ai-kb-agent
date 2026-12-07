package com.example.aikb.model.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record AppVO(Long id, String name, String description, String systemPrompt,
                    Map<String, String> promptVariables, Integer version,
                    Integer topK, Double minScore, Integer recallTopN, Boolean hybridEnabled,
                    Double semanticWeight, Double lexicalWeight, List<Long> kbIds,
                    List<String> toolNames,
                    Integer dailyRequestLimit, Integer dailyTokenLimit,
                    String apiKey, String tenantId, Boolean status, LocalDateTime createTime) {
}
