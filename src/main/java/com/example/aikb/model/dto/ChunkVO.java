package com.example.aikb.model.dto;

public record ChunkVO(Long id, Integer chunkIndex, String sectionTitle, Integer length,
                      String preview, String content, Boolean enabled) {
}
