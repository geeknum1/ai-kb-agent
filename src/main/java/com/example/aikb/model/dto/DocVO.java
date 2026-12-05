package com.example.aikb.model.dto;

import java.time.LocalDateTime;

public record DocVO(Long id, String fileName, String fileType, Long fileSize,
                    Integer chunkCount, String status, String uploader, String tenantId,
                    Long kbId, String errorMessage, LocalDateTime createTime) {
}
