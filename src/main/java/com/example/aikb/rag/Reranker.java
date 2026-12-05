package com.example.aikb.rag;

import java.util.List;

public interface Reranker {

    List<RankedChunk> rerank(String query, List<ScoredChunk> candidates);

    /** 按应用配置的语义/词面权重重排，默认实现忽略权重。 */
    default List<RankedChunk> rerank(String query, List<ScoredChunk> candidates,
                                     double semanticWeight, double lexicalWeight) {
        return rerank(query, candidates);
    }

    record RankedChunk(ChunkVector chunk, double score,
                       double semanticScore, double lexicalScore) {
    }
}
