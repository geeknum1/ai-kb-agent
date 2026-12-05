package com.example.aikb.rag;

import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 启动时重建内存向量索引；Milvus 等持久化存储跳过重建。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VectorIndexLoader implements ApplicationRunner {

    private final DocChunkMapper docChunkMapper;
    private final DocumentDocMapper documentDocMapper;
    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;

    @Override
    public void run(ApplicationArguments args) {
        if (vectorStore.persistent()) {
            int existing = vectorStore.size();
            if (existing != 0) {
                // -1 表示该实现不支持统计（如 Milvus），按已有数据处理
                log.info("向量存储为持久化实现，已有数据 {} 条，跳过启动重建", existing);
                return;
            }
            log.info("向量存储为持久化实现但当前为空，将从 MySQL 重建索引");
        }
        List<DocChunk> chunks = docChunkMapper.selectList(null);
        if (chunks.isEmpty()) {
            log.info("知识库为空，跳过向量索引重建");
            return;
        }
        Map<Long, String> fileNames = new HashMap<>();
        for (DocumentDoc document : documentDocMapper.selectList(null)) {
            fileNames.put(document.getId(), document.getFileName());
        }
        long start = System.currentTimeMillis();
        try {
            List<ChunkVector> vectors = new ArrayList<>(chunks.size());
            for (DocChunk chunk : chunks) {
                float[] vector = embeddingClient.embed(chunk.getContent());
                vectors.add(new ChunkVector(chunk.getId(), chunk.getDocId(),
                        chunk.getChunkIndex(), fileNames.getOrDefault(chunk.getDocId(), "unknown"),
                        chunk.getSectionTitle(), chunk.getContent(), chunk.getTenantId(), vector));
            }
            vectorStore.addAll(vectors);
            log.info("内存向量索引重建完成，共 {} 条，耗时 {} ms", vectors.size(),
                    System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.error("内存向量索引重建失败，检索将不可用：{}", e.getMessage());
        }
    }
}
