package com.example.aikb.rag;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本地重排：BM25 词面分（章节标题加权）与向量相似度加权融合。
 * <p>
 * 词面分不再按「本批最大值」归一化，而是除以此查询的理论上界
 * （每个 query 词 tf 趋于无穷时的 BM25 得分之和），因此同一阈值在不同查询、
 * 不同候选集下含义稳定，min-score 才具备可调性。idf 仍按候选集统计，
 * 跨批次存在小幅波动（候选数越多波动越小）。
 * <p>
 * 章节标题以固定 tf 增益参与打分，但不计入文档长度，避免标题把 BM25 的长度归一化带偏。
 */
@Component
public class LocalReranker implements Reranker {

    private static final double SEMANTIC_WEIGHT = 0.45D;
    private static final double LEXICAL_WEIGHT = 0.55D;
    /** 标题命中的等效词频增益 */
    private static final double TITLE_TF_BOOST = 2D;
    private static final double BM25_K1 = 1.2D;
    private static final double BM25_B = 0.75D;

    /** 中文高频虚词，避免「的/了/是」这类词把词面分算虚高 */
    private static final Set<String> STOPWORDS = Set.of(
            "的", "了", "在", "是", "和", "与", "及", "有", "这", "那", "就", "也", "都", "而",
            "吗", "呢", "吧", "啊", "呀", "什", "么", "怎", "如", "何", "起", "里", "中", "被",
            "把", "对", "从", "到", "会", "能", "要", "可", "以", "之", "其", "或", "等", "些",
            "请", "我", "你", "他", "她", "它", "什么", "怎么", "如何", "为什么", "是否", "可以",
            "我们", "你们", "他们", "一个", "这个", "那个");

    @Override
    public List<RankedChunk> rerank(String query, List<ScoredChunk> candidates) {
        return rerank(query, candidates, SEMANTIC_WEIGHT, LEXICAL_WEIGHT);
    }

    @Override
    public List<RankedChunk> rerank(String query, List<ScoredChunk> candidates,
                                    double semanticWeight, double lexicalWeight) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<String> queryTokens = new ArrayList<>();
        for (String token : TextTokenizer.distinctTokens(query)) {
            if (!STOPWORDS.contains(token)) {
                queryTokens.add(token);
            }
        }
        if (queryTokens.isEmpty()) {
            queryTokens = TextTokenizer.distinctTokens(query);
        }

        int total = candidates.size();
        Map<Long, Map<String, Integer>> contentCounts = new HashMap<>(total);
        Map<Long, Set<String>> titleTokens = new HashMap<>(total);
        Map<Long, Integer> contentLengths = new HashMap<>(total);
        Map<String, Integer> documentFrequency = new HashMap<>();
        int totalLength = 0;
        for (ScoredChunk candidate : candidates) {
            Map<String, Integer> counts = new HashMap<>();
            for (String token : TextTokenizer.tokenize(candidate.chunk().text())) {
                counts.merge(token, 1, Integer::sum);
            }
            Set<String> titles = new HashSet<>();
            String sectionTitle = candidate.chunk().sectionTitle();
            if (sectionTitle != null && !sectionTitle.isBlank()) {
                titles.addAll(TextTokenizer.distinctTokens(sectionTitle));
            }
            contentCounts.put(candidate.chunk().chunkId(), counts);
            titleTokens.put(candidate.chunk().chunkId(), titles);
            int length = 0;
            for (int count : counts.values()) {
                length += count;
            }
            contentLengths.put(candidate.chunk().chunkId(), length);
            totalLength += length;
            Set<String> appeared = new HashSet<>(counts.keySet());
            appeared.addAll(titles);
            for (String token : appeared) {
                documentFrequency.merge(token, 1, Integer::sum);
            }
        }
        double averageLength = total == 0 ? 1D : Math.max(1D, (double) totalLength / total);
        // 查询的理论上界：每个词都取 tf → ∞ 时的增益，保证词面分落在 [0,1] 且与批次无关。
        // 只统计在候选集中出现过的词：自然语言问句里的停用词碎片（"的时""什么"）永远匹配不上，
        // 计入分母只会把真正命中词的得分稀释掉。
        double lexicalUpperBound = 0D;
        for (String token : queryTokens) {
            if (documentFrequency.getOrDefault(token, 0) <= 0) {
                continue;
            }
            lexicalUpperBound += idf(token, total, documentFrequency) * (BM25_K1 + 1D);
        }

        List<RankedChunk> ranked = new ArrayList<>(total);
        for (ScoredChunk candidate : candidates) {
            long chunkId = candidate.chunk().chunkId();
            Map<String, Integer> counts = contentCounts.get(chunkId);
            Set<String> titles = titleTokens.getOrDefault(chunkId, Set.of());
            int length = contentLengths.getOrDefault(chunkId, 0);
            double bm25 = 0D;
            for (String token : queryTokens) {
                double tf = counts.getOrDefault(token, 0);
                if (titles.contains(token)) {
                    tf += TITLE_TF_BOOST;
                }
                if (tf <= 0) {
                    continue;
                }
                double idf = idf(token, total, documentFrequency);
                bm25 += idf * (tf * (BM25_K1 + 1D))
                        / (tf + BM25_K1 * (1D - BM25_B + BM25_B * length / averageLength));
            }
            double lexicalScore = lexicalUpperBound <= 0 ? 0D : Math.min(1D, bm25 / lexicalUpperBound);
            double semanticScore = Math.max(0D, Math.min(1D, candidate.score()));
            double blended = semanticWeight * semanticScore + lexicalWeight * lexicalScore;
            ranked.add(new RankedChunk(candidate.chunk(), blended, semanticScore, lexicalScore));
        }
        ranked.sort(Comparator.comparingDouble(RankedChunk::score).reversed());
        return ranked;
    }

    private static double idf(String token, int total, Map<String, Integer> documentFrequency) {
        int df = documentFrequency.getOrDefault(token, 0);
        return Math.log(1D + (total - df + 0.5D) / (df + 0.5D));
    }
}
