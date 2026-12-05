package com.example.aikb.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 语义重排的排序契约：语义相近的父块应压过字面更「像」但语义无关的切片。
 */
class SemanticRerankerTest {

    @Test
    void prefersSemanticallyCloseParentBlock() {
        // embedAll 走接口默认实现（逐条调用 embed），保证批量与单条口径一致
        EmbeddingClient embedding = mock(EmbeddingClient.class);
        when(embedding.embed(anyString())).thenAnswer(invocation -> {
            String text = invocation.getArgument(0);
            if (text.contains("退款要几天")) {
                // 查询向量：「退款」意图方向
                return new float[]{1f, 0f};
            }
            if (text.contains("退货")) {
                return new float[]{1f, 0f};
            }
            if (text.contains("发票")) {
                return new float[]{0f, 1f};
            }
            return new float[]{0.5f, 0.5f};
        });
        when(embedding.dimension()).thenReturn(2);
        when(embedding.embedAll(org.mockito.ArgumentMatchers.anyList())).thenCallRealMethod();

        ParentBlockService parents = mock(ParentBlockService.class);
        when(parents.narrowText(1L, 3, "退费", "退款要几天"))
                .thenReturn("自收到退货之日起 7 日内原路退回");
        when(parents.narrowText(2L, 1, "开票", "退款要几天发票怎么开"))
                .thenReturn("发票在订单完成后开具");

        SemanticReranker reranker = new SemanticReranker(embedding, parents, new LocalReranker());

        List<Reranker.RankedChunk> ranked = reranker.rerank("退款要几天", List.of(
                chunk(1L, 3, "退费", "退款要几天", 0.42D),
                chunk(2L, 1, "开票", "退款要几天发票怎么开", 0.45D)), 0.45D, 0.55D);

        assertThat(ranked).hasSize(2);
        assertThat(ranked.get(0).chunk().docId()).isEqualTo(1L);
        assertThat(ranked.get(0).semanticScore()).isGreaterThan(ranked.get(1).semanticScore());
    }

    private static ScoredChunk chunk(Long docId, int index, String section, String text, double score) {
        ChunkVector vector = new ChunkVector(docId * 100 + index, docId, index,
                "doc-" + docId + ".md", section, text, "east", new float[]{0f, 0f});
        return new ScoredChunk(vector, score);
    }
}
