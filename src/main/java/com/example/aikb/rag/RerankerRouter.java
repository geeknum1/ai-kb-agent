package com.example.aikb.rag;

import com.example.aikb.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 重排路由：按配置选择本地 BM25 融合或远程重排，远程失败自动回退本地。
 */
@Slf4j
@Primary
@Component
@RequiredArgsConstructor
public class RerankerRouter implements Reranker {

    private final LocalReranker localReranker;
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
                log.warn("远程重排失败，回退本地重排：{}", e.getMessage());
            }
        }
        return localReranker.rerank(query, candidates, semanticWeight, lexicalWeight);
    }
}
