package com.example.aikb.rag;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本地重排：BM25 词面分（章节标题加权）与向量相似度加权融合。
 * 作用等同于一个小型 Rerank 模型，先把与问题真正相关的片段顶到前面。
 */
@Component
public class LocalReranker implements Reranker {

    private static final double SEMANTIC_WEIGHT = 0.45D;
    private static final double LEXICAL_WEIGHT = 0.55D;
    private static final double TITLE_BOOST = 3D;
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
        Map<Long, Map<String, Integer>> tokenCounts = new HashMap<>(total);
        Map<Long, Integer> lengths = new HashMap<>(total);
        Map<String, Integer> documentFrequency = new HashMap<>();
        int totalLength = 0;
        for (ScoredChunk candidate : candidates) {
            Map<String, Integer> counts = new HashMap<>();
            for (String token : TextTokenizer.tokenize(candidate.chunk().text())) {
                counts.merge(token, 1, Integer::sum);
            }
            String sectionTitle = candidate.chunk().sectionTitle();
            if (sectionTitle != null && !sectionTitle.isBlank()) {
                for (String token : TextTokenizer.tokenize(sectionTitle)) {
                    counts.merge(token, (int) TITLE_BOOST, Integer::sum);
                }
            }
            tokenCounts.put(candidate.chunk().chunkId(), counts);
            int length = 0;
            for (int count : counts.values()) {
                length += count;
            }
            lengths.put(candidate.chunk().chunkId(), length);
            totalLength += length;
            for (String token : counts.keySet()) {
                documentFrequency.merge(token, 1, Integer::sum);
            }
        }
        double averageLength = total == 0 ? 1D : Math.max(1D, (double) totalLength / total);

        List<RankedChunk> ranked = new ArrayList<>(total);
        List<Double> bm25Scores = new ArrayList<>(total);
        double maxBm25 = 0D;
        for (ScoredChunk candidate : candidates) {
            Map<String, Integer> counts = tokenCounts.get(candidate.chunk().chunkId());
            int length = lengths.get(candidate.chunk().chunkId());
            double bm25 = 0D;
            for (String token : queryTokens) {
                int tf = counts.getOrDefault(token, 0);
                if (tf <= 0) {
                    continue;
                }
                double idf = Math.log(1D + (total - documentFrequency.getOrDefault(token, 0) + 0.5D)
                        / (documentFrequency.getOrDefault(token, 0) + 0.5D));
                bm25 += idf * (tf * (BM25_K1 + 1D))
                        / (tf + BM25_K1 * (1D - BM25_B + BM25_B * length / averageLength));
            }
            bm25Scores.add(bm25);
            maxBm25 = Math.max(maxBm25, bm25);
        }

        for (int i = 0; i < candidates.size(); i++) {
            ScoredChunk candidate = candidates.get(i);
            double lexicalScore = maxBm25 <= 0 ? 0D : Math.min(1D, bm25Scores.get(i) / maxBm25);
            double semanticScore = Math.max(0D, Math.min(1D, candidate.score()));
            double blended = semanticWeight * semanticScore + lexicalWeight * lexicalScore;
            ranked.add(new RankedChunk(candidate.chunk(), blended, semanticScore, lexicalScore));
        }
        ranked.sort(Comparator.comparingDouble(RankedChunk::score).reversed());
        return ranked;
    }
}
