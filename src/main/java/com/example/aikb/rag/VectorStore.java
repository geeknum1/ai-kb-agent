package com.example.aikb.rag;

import java.util.Collection;
import java.util.List;

/**
 * 向量存储抽象：内存实现用于本地开发，Milvus 实现用于持久化与规模化检索。
 */
public interface VectorStore {

    void addAll(Collection<ChunkVector> vectors);

    void removeByDocId(Long docId);

    void clear();

    int size();

    List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId);

    /** 带文档范围过滤的检索；docIds 为 null 表示不过滤，空集合表示无可用文档。 */
    default List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId,
                                     Collection<Long> docIds) {
        return search(query, topK, minScore, tenantId);
    }

    /** 按切片 id 删除向量，用于分段停用或编辑后重建。 */
    void removeByChunkIds(Collection<Long> chunkIds);

    /**
     * 列出已入库的切片 id，用于与 MySQL 做一致性巡检。
     * 不支持列举的实现返回 null（巡检会跳过并给出提示）。
     */
    default List<Long> ids() {
        return null;
    }

    /** 是否支持全量扫描重排（小知识库场景）。 */
    default boolean supportsFullScan() {
        return true;
    }

    /** 数据是否持久化；持久化存储启动时不需要重建索引。 */
    default boolean persistent() {
        return false;
    }
}
