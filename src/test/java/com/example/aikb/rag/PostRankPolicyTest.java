package com.example.aikb.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PostRankPolicyTest {

    private static Reranker.RankedChunk chunk(long chunkId, long docId, double score) {
        ChunkVector vector = new ChunkVector(chunkId, docId, (int) chunkId, "f" + docId + ".md",
                "sec", "text-" + chunkId, "east", new float[0]);
        return new Reranker.RankedChunk(vector, score, score, 0D);
    }

    @Test
    void docFocusPullsUpConsistentlyStrongDocument() {
        // doc1 只有一条偶然高分；doc2 两条都接近头部——聚焦后 doc2 的第二条应反超 doc1 的孤条
        List<Reranker.RankedChunk> ranked = List.of(
                chunk(1, 1, 0.60),
                chunk(2, 2, 0.58),
                chunk(3, 2, 0.57),
                chunk(4, 1, 0.30));
        List<Reranker.RankedChunk> focused = PostRankPolicy.docFocus(ranked, 0.35);
        assertThat(focused.get(0).chunk().docId()).isEqualTo(2L);
        assertThat(focused.get(1).chunk().docId()).isEqualTo(2L);
        // 语义/词法分量保持原值，便于命中测试解释
        assertThat(focused.get(0).semanticScore()).isEqualTo(0.58);
    }

    @Test
    void docFocusDisabledKeepsOrder() {
        List<Reranker.RankedChunk> ranked = List.of(chunk(1, 1, 0.6), chunk(2, 2, 0.5));
        assertThat(PostRankPolicy.docFocus(ranked, 0D)).isSameAs(ranked);
    }

    @Test
    void cutoffDropsLaggingTailButKeepsHead() {
        List<Reranker.RankedChunk> sorted = List.of(
                chunk(1, 1, 0.60),
                chunk(2, 1, 0.55),
                chunk(3, 2, 0.40),
                chunk(4, 3, 0.35));
        List<Reranker.RankedChunk> kept = PostRankPolicy.cutoff(sorted, 0.80);
        assertThat(kept).extracting(c -> c.chunk().chunkId()).containsExactly(1L, 2L);
    }

    @Test
    void cutoffAlwaysKeepsAtLeastOne() {
        List<Reranker.RankedChunk> sorted = List.of(chunk(1, 1, 0.60), chunk(2, 2, 0.10));
        assertThat(PostRankPolicy.cutoff(sorted, 0.95)).hasSize(1);
        assertThat(PostRankPolicy.cutoff(sorted, 0D)).isSameAs(sorted);
    }

    @Test
    void docAnchorFillsQuotaFromLeadingDocument() {
        // 首篇 0.60，次篇 0.40：领先足够明显，锚文档应占 4 个槽位，第 5 位回填全局次名
        List<Reranker.RankedChunk> ranked = List.of(
                chunk(1, 1, 0.60),
                chunk(2, 2, 0.40),
                chunk(3, 1, 0.38),
                chunk(4, 3, 0.36),
                chunk(5, 1, 0.34),
                chunk(6, 1, 0.32));
        List<Reranker.RankedChunk> anchored = PostRankPolicy.docAnchor(ranked, 5, 4, 0.08);
        assertThat(anchored).hasSize(5);
        assertThat(anchored.subList(0, 4)).extracting(c -> c.chunk().docId())
                .containsOnly(1L);
        // 第 5 位是全局第 2 名（doc2），不是锚文档的第 4 条
        assertThat(anchored.get(4).chunk().chunkId()).isEqualTo(2L);
        assertThat(anchored.get(4).chunk().docId()).isEqualTo(2L);
    }

    @Test
    void docAnchorSkippedWhenLeadIsNotClear() {
        // 0.60 vs 0.58 只差 3.4%，低于 8% 门槛，视为首篇只是偶然胜出，保持全局排序
        List<Reranker.RankedChunk> ranked = List.of(
                chunk(1, 1, 0.60),
                chunk(2, 2, 0.58),
                chunk(3, 1, 0.30),
                chunk(4, 1, 0.28));
        List<Reranker.RankedChunk> anchored = PostRankPolicy.docAnchor(ranked, 4, 4, 0.08);
        assertThat(anchored).isSameAs(ranked);
    }

    @Test
    void docAnchorDisabledByZeroQuotaOrFullQuota() {
        List<Reranker.RankedChunk> ranked = List.of(chunk(1, 1, 0.6), chunk(2, 2, 0.5), chunk(3, 1, 0.4));
        assertThat(PostRankPolicy.docAnchor(ranked, 3, 0, 0.08)).isSameAs(ranked);
        // 配额等于 topK 等于「只留锚文档」，会让锚选错的题全盘皆输，故视为关闭
        assertThat(PostRankPolicy.docAnchor(ranked, 3, 3, 0.08)).isSameAs(ranked);
    }
}