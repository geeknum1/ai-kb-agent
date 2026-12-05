package com.example.aikb.model.dto;

import java.util.List;

/**
 * 对外开放接口的响应：只暴露回答、来源摘要与用量，不返回内部会话与工具细节。
 */
public record OpenChatResponse(String requestId, String answer, boolean refused, boolean degraded,
                               List<Source> sources, int promptTokens, int completionTokens, long elapsedMs) {

    public record Source(Long docId, String fileName, String sectionTitle, Integer chunkIndex, double score) {
    }

    public static OpenChatResponse from(AskResponse response) {
        List<Source> sources = response.sources() == null ? List.of() : response.sources().stream()
                .map(item -> new Source(item.docId(), item.fileName(), item.sectionTitle(),
                        item.chunkIndex(), item.score()))
                .toList();
        return new OpenChatResponse(response.requestId(), response.answer(), response.refused(),
                response.degraded(), sources, response.promptTokens(), response.completionTokens(),
                response.elapsedMs());
    }
}
