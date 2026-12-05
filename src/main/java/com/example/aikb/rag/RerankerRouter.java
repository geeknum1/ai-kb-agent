package com.example.aikb.rag;

import com.example.aikb.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 重排路由：
 * <ul>
 *   <li>{@code semantic}（默认）——父块粒度的向量语义重排，本地 ONNX 推理，无需外部服务</li>
 *   <li>{@code http} ——远程 cross-encoder rerank，失败自动回退语义重排</li>
 *   <li>{@code local} ——纯 BM25 词法重排，最省算力，用于对照与兜底降级</li>
 * </ul>
 */
@Slf4j
@Primary
@Component
@RequiredArgsConstructor
public class RerankerRouter implements Reranker {

    private final LocalReranker localReranker;
    private final SemanticReranker semanticReranker;
    private final HttpReranker httpReranker;
    private final AiProperties aiProperties;

    @Override
    public List<RankedChunk> rerank(String query, List<ScoredChunk> candidates) {
        return rerank(query, candidates, 0.45D, 0.55D);
    }

    @Override
    public List<RankedChunk> rerank(String query, List<ScoredChunk> candidates,
                                    double semanticWeight, double lexicalWeight) {
        String provider = aiProperties.getRag().getRerank().getProvider();
        if ("http".equalsIgnoreCase(provider)) {
            try {
                return httpReranker.rerank(query, candidates, semanticWeight, lexicalWeight);
            } catch (Exception e) {
                log.warn("远程重排失败，回退语义重排：{}", e.getMessage());
                return semantic(query, candidates, semanticWeight, lexicalWeight);
            }
        }
        if ("local".equalsIgnoreCase(provider)) {
            return localReranker.rerank(query, candidates, semanticWeight, lexicalWeight);
        }
        return semantic(query, candidates, semanticWeight, lexicalWeight);
    }

    private List<RankedChunk> semantic(String query, List<ScoredChunk> candidates,
                                       double semanticWeight, double lexicalWeight) {
        try {
            return semanticReranker.rerank(query, candidates, semanticWeight, lexicalWeight);
        } catch (Exception e) {
            log.warn("语义重排失败，回退词法重排：{}", e.getMessage());
            return localReranker.rerank(query, candidates, semanticWeight, lexicalWeight);
        }
    }
}
