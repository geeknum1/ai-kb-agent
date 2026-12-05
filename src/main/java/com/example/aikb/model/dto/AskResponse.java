package com.example.aikb.model.dto;

import java.util.List;

public record AskResponse(
        String requestId,
        String sessionId,
        String answer,
        boolean refused,
        boolean degraded,
        List<SourceRef> sources,
        int promptTokens,
        int completionTokens,
        long elapsedMs) {

    public record SourceRef(Long docId, String fileName, String sectionTitle, int chunkIndex,
                            double score, String snippet, Long chunkId) {
    }
}
