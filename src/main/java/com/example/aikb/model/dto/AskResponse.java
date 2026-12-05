package com.example.aikb.model.dto;

import java.util.List;

/**
 * 问答响应。除答案与来源外，额外返回可溯源信息：
 * <ul>
 *   <li>{@code grounded}：答案是否带有合法引用（非拒答且引用编号都在资料范围内）。只校验引用结构，
 *   不冒充「内容被资料支持」的语义判断；</li>
 *   <li>{@code citations}：引用标注总数，{@code invalidCitations}：越界编号数。</li>
 * </ul>
 * 前端可据此把「无引用回答」标黄，运营可据此抽检模型幻觉。
 */
public record AskResponse(
        String requestId,
        String sessionId,
        String answer,
        boolean refused,
        boolean degraded,
        List<SourceRef> sources,
        int promptTokens,
        int completionTokens,
        long elapsedMs,
        boolean grounded,
        int citations,
        int invalidCitations) {

    public record SourceRef(Long docId, String fileName, String sectionTitle, int chunkIndex,
                            double score, String snippet, Long chunkId) {
    }
}
