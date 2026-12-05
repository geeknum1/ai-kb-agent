package com.example.aikb.rag;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内向量索引，默认实现。重启后由 VectorIndexLoader 从 MySQL 重建。
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "ai.vector.store", havingValue = "memory", matchIfMissing = true)
public class InMemoryVectorStore implements VectorStore {

    private final Map<Long, ChunkVector> items = new ConcurrentHashMap<>();

    @Override
    public void addAll(Collection<ChunkVector> vectors) {
        for (ChunkVector vector : vectors) {
            items.put(vector.chunkId(), vector);
        }
    }

    @Override
    public void removeByDocId(Long docId) {
        items.values().removeIf(item -> docId.equals(item.docId()));
    }

    @Override
    public void clear() {
        items.clear();
    }

    @Override
    public int size() {
        return items.size();
    }

    @Override
    public void removeByChunkIds(Collection<Long> chunkIds) {
        if (chunkIds == null) {
            return;
        }
        for (Long chunkId : chunkIds) {
            items.remove(chunkId);
        }
    }

    @Override
    public List<Long> ids() {
        return new ArrayList<>(items.keySet());
    }

    @Override
    public List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId) {
        return search(query, topK, minScore, tenantId, null);
    }

    @Override
    public List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId,
                                    Collection<Long> docIds) {
        if (docIds != null && docIds.isEmpty()) {
            return List.of();
        }
        if (query == null || query.length == 0 || items.isEmpty()) {
            return List.of();
        }
        double queryNorm = norm(query);
        if (queryNorm == 0) {
            return List.of();
        }
        boolean filterTenant = tenantId != null && !tenantId.isBlank();
        List<ScoredChunk> candidates = new ArrayList<>();
        for (ChunkVector item : items.values()) {
            if (filterTenant && !tenantId.equalsIgnoreCase(item.tenantId())) {
                continue;
            }
            if (docIds != null && !docIds.contains(item.docId())) {
                continue;
            }
            if (item.vector() == null || item.vector().length != query.length) {
                continue;
            }
            double itemNorm = norm(item.vector());
            if (itemNorm == 0) {
                continue;
            }
            double dot = 0;
            for (int i = 0; i < query.length; i++) {
                dot += query[i] * item.vector()[i];
            }
            // 与 PGVector/Milvus 的 cosine 口径保持一致，避免切换向量库后 min-score 语义漂移
            double score = dot / (queryNorm * itemNorm);
            if (score >= minScore) {
                candidates.add(new ScoredChunk(item, score));
            }
        }
        candidates.sort(Comparator.comparingDouble(ScoredChunk::score).reversed());
        return candidates.size() > topK ? new ArrayList<>(candidates.subList(0, topK)) : candidates;
    }

    private static double norm(float[] vector) {
        double sum = 0;
        for (float v : vector) {
            sum += v * v;
        }
        return Math.sqrt(sum);
    }
}
