package com.example.aikb.model.dto;

import java.time.LocalDateTime;

public record KnowledgeBaseVO(Long id, String name, String description, String tenantId,
                              int docCount, int chunkCount, LocalDateTime createTime) {
}
