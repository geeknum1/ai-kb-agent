package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.rag.ChunkVector;
import com.example.aikb.rag.EmbeddingClient;
import com.example.aikb.rag.EmbeddingText;
import com.example.aikb.rag.RagMetrics;
import com.example.aikb.rag.VectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 索引一致性巡检：MySQL 里的可用切片与向量库里的向量必须一一对应。
 * <p>
 * 这个能力来自一次真实事故——本地库被意外重建后只剩 12 篇种子文档，向量库却还是旧的 1178 条，
 * 评测命中率从 0.86 掉到 0.18，而监控上「服务健康、检索 200」看不出任何异常。
 * 典型的不一致有两类：
 * <ul>
 *   <li><b>missing</b>：切片在 MySQL 里但向量库没有（重建库、写入失败、embedding 超时），检索直接漏召回；</li>
 *   <li><b>orphan</b>：向量库还有已删除/已停用切片的向量，检索会把已下线内容答出来，属于数据越权。</li>
 * </ul>
 * 巡检只读；修复由管理接口显式触发（{@code repair=true}），避免启动时误删。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class IndexConsistencyService {

    /** 单次修复上限，防止大库一次性打爆内存与 embedding 配额 */
    private static final int REPAIR_LIMIT = 2000;
    private static final int SAMPLE_SIZE = 10;

    private final DocChunkMapper docChunkMapper;
    private final DocumentDocMapper documentDocMapper;
    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;
    private final RagMetrics ragMetrics;

    public record Report(boolean supported,
                         int mysqlChunks,
                         int vectorChunks,
                         int missing,
                         int orphans,
                         int repaired,
                         int removed,
                         long elapsedMs,
                         List<Long> missingSample,
                         List<Long> orphanSample) {
    }

    public Report check(boolean repair) {
        long start = System.currentTimeMillis();
        List<Long> vectorIds = vectorStore.ids();
        if (vectorIds == null) {
            log.info("当前向量存储不支持 id 列举，跳过一致性巡检");
            return new Report(false, 0, 0, 0, 0, 0, 0,
                    System.currentTimeMillis() - start, List.of(), List.of());
        }
        Set<Long> vectorSet = new HashSet<>(vectorIds);
        Set<Long> mysqlSet = enabledChunkIds();

        List<Long> missing = new ArrayList<>();
        for (Long id : mysqlSet) {
            if (!vectorSet.contains(id)) {
                missing.add(id);
            }
        }
        List<Long> orphans = new ArrayList<>();
        for (Long id : vectorSet) {
            if (!mysqlSet.contains(id)) {
                orphans.add(id);
            }
        }
        ragMetrics.indexInconsistency(missing.size(), orphans.size());

        int repaired = 0;
        int removed = 0;
        if (repair) {
            repaired = repairMissing(missing);
            removed = removeOrphans(orphans);
        }

        Report report = new Report(true, mysqlSet.size(), vectorSet.size(),
                missing.size(), orphans.size(), repaired, removed,
                System.currentTimeMillis() - start,
                sample(missing), sample(orphans));
        if (missing.isEmpty() && orphans.isEmpty()) {
            log.info("索引一致性巡检通过：MySQL {} 切片、向量库 {} 条", report.mysqlChunks(), report.vectorChunks());
        } else {
            log.warn("索引一致性巡检发现偏差：missing={} orphan={}（repair={}，已补 {}，已清 {}），"
                            + "missing 样例={}，orphan 样例={}",
                    report.missing(), report.orphans(), repair, repaired, removed,
                    report.missingSample(), report.orphanSample());
        }
        return report;
    }

    /**
     * 启动后异步巡检一次，只告警不修复：修复涉及向量重建与删除，必须人工确认后走接口。
     * 放在独立线程里，避免拖慢启动与健康检查。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void checkOnStartup() {
        Thread thread = new Thread(() -> {
            try {
                check(false);
            } catch (Exception e) {
                log.warn("启动索引一致性巡检失败：{}", e.getMessage());
            }
        }, "index-consistency-check");
        thread.setDaemon(true);
        thread.start();
    }

    private Set<Long> enabledChunkIds() {
        // 用字符串列名而不是 lambda：巡检只取 id，列名固定，且避免依赖 MyBatis-Plus 的 lambda 缓存初始化
        List<DocChunk> chunks = docChunkMapper.selectList(
                new QueryWrapper<DocChunk>()
                        .select("id")
                        .eq("enabled", true));
        Set<Long> ids = new LinkedHashSet<>(chunks.size());
        for (DocChunk chunk : chunks) {
            ids.add(chunk.getId());
        }
        return ids;
    }

    private int repairMissing(List<Long> missing) {
        if (missing.isEmpty()) {
            return 0;
        }
        List<Long> batchIds = missing.size() > REPAIR_LIMIT ? missing.subList(0, REPAIR_LIMIT) : missing;
        List<DocChunk> chunks = docChunkMapper.selectBatchIds(batchIds);
        if (chunks.isEmpty()) {
            return 0;
        }
        Map<Long, DocumentDoc> documents = new HashMap<>();
        for (DocumentDoc document : documentDocMapper.selectList(null)) {
            documents.put(document.getId(), document);
        }
        int repaired = 0;
        for (DocChunk chunk : chunks) {
            try {
                DocumentDoc document = documents.get(chunk.getDocId());
                String fileName = document == null ? "unknown" : document.getFileName();
                String tenantId = chunk.getTenantId() != null
                        ? chunk.getTenantId()
                        : (document == null ? null : document.getTenantId());
                float[] vector = embeddingClient.embed(
                        EmbeddingText.of(fileName, chunk.getSectionTitle(), chunk.getContent()));
                vectorStore.addAll(List.of(new ChunkVector(chunk.getId(), chunk.getDocId(),
                        chunk.getChunkIndex(), fileName, chunk.getSectionTitle(),
                        chunk.getContent(), tenantId, vector)));
                repaired++;
            } catch (Exception e) {
                log.warn("补建向量失败，chunkId={}：{}", chunk.getId(), e.getMessage());
            }
        }
        return repaired;
    }

    private int removeOrphans(List<Long> orphans) {
        if (orphans.isEmpty()) {
            return 0;
        }
        List<Long> batch = orphans.size() > REPAIR_LIMIT ? orphans.subList(0, REPAIR_LIMIT) : orphans;
        vectorStore.removeByChunkIds(batch);
        return batch.size();
    }

    private static List<Long> sample(List<Long> ids) {
        return ids.size() <= SAMPLE_SIZE ? List.copyOf(ids) : List.copyOf(ids.subList(0, SAMPLE_SIZE));
    }
}
