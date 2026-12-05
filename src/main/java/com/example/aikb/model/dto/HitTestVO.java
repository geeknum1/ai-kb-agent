package com.example.aikb.model.dto;

public record HitTestVO(Long chunkId, Long docId, Long kbId, String fileName, String sectionTitle,
                        Integer chunkIndex, double score, double semanticScore,
                        double lexicalScore, String content) {
}
