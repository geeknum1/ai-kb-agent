package com.example.aikb.rag;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语义重排：用同一套 BGE 向量，在「父块」粒度上重算查询相似度。
 * <p>
 * 与词法重排（BM25）的区别不只是权重：词法只看字面是否出现，问「退款要几天」和
 * 条款里写「自收到退货之日起 7 日内原路退回」字面几乎不重叠，词法分会很低；
 * 父块向量能把这类语义对得上。父块又比小切片多了上下文，减少「题面/代码/输出被切散」的误判。
 * <p>
 * 只对前 {@value #DENSE_CANDIDATE_LIMIT} 个候选做向量推理：BGE-small 单条约 5~10ms，
 * 全量 50 条首问会到 500ms 量级；父块向量按内容缓存，命中后基本零成本。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SemanticReranker implements Reranker {

    /** 参与向量重排的候选数上限；预热覆盖后基本全部命中缓存 */
    private static final int DENSE_CANDIDATE_LIMIT = 50;
    /** 父块向量缓存条数 */
    private static final int EMBED_CACHE_LIMIT = 20000;
    /** 预热上限：切片数超过该值的库不在启动时全量预热 */
    private static final int WARMUP_MAX_CHUNKS = 5000;
    /** 预热批量大小 */
    private static final int WARMUP_BATCH = 32;

    private final EmbeddingClient embeddingClient;
    private final ParentBlockService parentBlockService;
    private final LocalReranker localReranker;

    private final Map<String, float[]> embedCache = Collections.synchronizedMap(
            new LinkedHashMap<>(512, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, float[]> eldest) {
                    return size() > EMBED_CACHE_LIMIT;
                }
            });

    /**
     * 启动预热：把全库父块向量提前算进缓存。放后台线程执行，不阻塞启动；
     * 预热未完成期间的查询走「按需批量推理」，结果一致只是首次稍慢。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void warmUpOnStartup() {
        Thread worker = new Thread(this::warmUpSafely, "parent-vector-warmup");
        worker.setDaemon(true);
        worker.start();
    }

    private void warmUpSafely() {
        try {
            List<String> texts = parentBlockService.warmUp(WARMUP_MAX_CHUNKS);
            if (texts.isEmpty()) {
                return;
            }
            long start = System.currentTimeMillis();
            int embedded = 0;
            for (int i = 0; i < texts.size(); i += WARMUP_BATCH) {
                List<String> batch = texts.subList(i, Math.min(texts.size(), i + WARMUP_BATCH));
                List<float[]> vectors = embeddingClient.embedAll(batch);
                for (int j = 0; j < batch.size() && j < vectors.size(); j++) {
                    embedCache.put(HashUtil.sha256Hex(batch.get(j)), vectors.get(j));
                }
                embedded += Math.min(batch.size(), vectors.size());
            }
            log.info("父块向量预热完成：{} 段，用时 {} ms", embedded, System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.warn("父块向量预热失败，改为查询时按需计算：{}", e.getMessage());
        }
    }

    @Override
    public List<RankedChunk> rerank(String query, List<ScoredChunk> candidates) {        return rerank(query, candidates, 0.45D, 0.55D);
    }

    @Override
    public List<RankedChunk> rerank(String query, List<ScoredChunk> candidates,
                                    double semanticWeight, double lexicalWeight) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        // 词法分直接复用 BM25 实现，保证与本地上限归一化口径一致
        Map<Long, Double> lexicalScores = new HashMap<>(candidates.size());
        for (RankedChunk item : localReranker.rerank(query, candidates, semanticWeight, lexicalWeight)) {
            lexicalScores.put(item.chunk().chunkId(), item.lexicalScore());
        }

        float[] queryVector = null;
        try {
            queryVector = embeddingClient.embed(query);
        } catch (Exception e) {
            log.warn("查询向量化失败，语义重排退化为词法：{}", e.getMessage());
        }

        int limit = Math.min(candidates.size(), DENSE_CANDIDATE_LIMIT);
        // 先收集未命中的父块文本，一次批量前向补齐缓存——逐条推理会把 P95 拖到数百毫秒
        if (queryVector != null) {
            List<String> missingTexts = new ArrayList<>();
            List<String> missingKeys = new ArrayList<>();
            for (int i = 0; i < limit; i++) {
                ChunkVector chunk = candidates.get(i).chunk();
                String parent = parentBlockService.narrowText(
                        chunk.docId(), chunk.chunkIndex(), chunk.sectionTitle(), chunk.text());
                String key = HashUtil.sha256Hex(parent == null ? "" : parent);
                if (embedCache.containsKey(key)) {
                    continue;
                }
                missingKeys.add(key);
                missingTexts.add(parent);
            }
            if (!missingTexts.isEmpty()) {
                try {
                    List<float[]> vectors = embeddingClient.embedAll(missingTexts);
                    for (int i = 0; i < missingKeys.size() && i < vectors.size(); i++) {
                        embedCache.put(missingKeys.get(i), vectors.get(i));
                    }
                } catch (Exception e) {
                    log.warn("父块批量向量化失败，语义分回退粗召回分：{}", e.getMessage());
                }
            }
        }

        List<RankedChunk> ranked = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            ScoredChunk candidate = candidates.get(i);
            ChunkVector chunk = candidate.chunk();
            double lexical = lexicalScores.getOrDefault(chunk.chunkId(), 0D);
            double dense;
            float[] parentVector = null;
            if (queryVector != null && i < limit) {
                String parent = parentBlockService.narrowText(
                        chunk.docId(), chunk.chunkIndex(), chunk.sectionTitle(), chunk.text());
                parentVector = embedCache.get(HashUtil.sha256Hex(parent == null ? "" : parent));
            }
            if (queryVector == null || parentVector == null) {
                // 超出预算或向量化失败：沿用粗召回相似度，避免排序突变
                dense = clamp(candidate.score());
            } else {
                dense = clamp(cosine(queryVector, parentVector));
            }
            double score = semanticWeight * dense + lexicalWeight * lexical;
            ranked.add(new RankedChunk(chunk, score, dense, lexical));
        }
        ranked.sort(Comparator.comparingDouble(RankedChunk::score).reversed());
        return ranked;
    }

    private static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0D;
        }
        double dot = 0D;
        double normA = 0D;
        double normB = 0D;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA <= 0D || normB <= 0D) {
            return 0D;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static double clamp(double value) {
        return Math.max(0D, Math.min(1D, value));
    }
}
