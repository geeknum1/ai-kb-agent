package com.example.aikb.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalRerankerTest {

    private final LocalReranker reranker = new LocalReranker();

    private static ChunkVector chunk(long id, String section, String text) {
        return new ChunkVector(id, 1L, (int) id, "制度.pdf", section, text, "east", new float[0]);
    }

    @Test
    void lexicalScoreIsStableAcrossCandidateSets() {
        ScoredChunk perfect = new ScoredChunk(chunk(1, "退货规则", "签收后 7 天内可以无理由退货"), 0.6D);
        ScoredChunk unrelated = new ScoredChunk(chunk(2, "发票", "开票信息与税率说明"), 0.1D);
        List<Reranker.RankedChunk> small = reranker.rerank("退货", List.of(perfect, unrelated), 0.45D, 0.55D);

        // 换一批候选（新增一个词面同样很强的干扰项），perfect 的词面分不应被压低
        ScoredChunk another = new ScoredChunk(chunk(3, "退货时效", "退货时效为三个工作日"), 0.2D);
        List<Reranker.RankedChunk> large = reranker.rerank("退货", List.of(perfect, unrelated, another), 0.45D, 0.55D);

        double smallLexical = lexicalOf(small, 1L);
        double largeLexical = lexicalOf(large, 1L);
        // idf 仍按候选集统计，跨批次会有小幅波动；关键是不能再出现「本批最高分恒为 1」的漂移
        assertEquals(smallLexical, largeLexical, 0.05D,
                "词面分应基本只取决于查询与切片自身，不随候选集大幅变化");
        assertTrue(smallLexical > 0.2D, "完全命中查询词的切片词面分不应过低，实际：" + smallLexical);
    }

    @Test
    void semanticAndLexicalBothMatter() {
        ScoredChunk semanticOnly = new ScoredChunk(chunk(10, "流程", "客户申请退款需要经过审核与回访"), 0.9D);
        ScoredChunk lexicalOnly = new ScoredChunk(chunk(11, "退货规则", "退货需在 7 天内提出"), 0.2D);
        List<Reranker.RankedChunk> ranked = reranker.rerank("退货规则", List.of(semanticOnly, lexicalOnly), 0.45D, 0.55D);
        assertEquals(2, ranked.size());
        assertTrue(ranked.get(0).score() >= ranked.get(1).score());
    }

    @Test
    void emptyCandidatesReturnEmpty() {
        assertEquals(List.of(), reranker.rerank("退货", List.of()));
    }

    private static double lexicalOf(List<Reranker.RankedChunk> ranked, long chunkId) {
        return ranked.stream()
                .filter(item -> item.chunk().chunkId() == chunkId)
                .map(Reranker.RankedChunk::lexicalScore)
                .findFirst()
                .orElseThrow();
    }
}
