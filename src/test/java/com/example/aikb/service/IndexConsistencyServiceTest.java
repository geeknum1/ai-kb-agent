package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.rag.ChunkVector;
import com.example.aikb.rag.EmbeddingClient;
import com.example.aikb.rag.RagMetrics;
import com.example.aikb.rag.ScoredChunk;
import com.example.aikb.rag.VectorStore;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IndexConsistencyServiceTest {

    private DocChunkMapper chunkMapper;
    private DocumentDocMapper documentMapper;
    private EmbeddingClient embeddingClient;
    private FakeVectorStore vectorStore;
    private IndexConsistencyService service;

    @BeforeEach
    void setUp() {
        chunkMapper = mock(DocChunkMapper.class);
        documentMapper = mock(DocumentDocMapper.class);
        embeddingClient = mock(EmbeddingClient.class);
        vectorStore = new FakeVectorStore();
        service = new IndexConsistencyService(chunkMapper, documentMapper, embeddingClient,
                vectorStore, new RagMetrics(new SimpleMeterRegistry()));
        when(embeddingClient.embed(any(String.class))).thenReturn(new float[]{0.1f, 0.2f});
    }

    @Test
    void reportsInSyncWhenIdsMatch() {
        mockChunks(1L, 2L, 3L);
        vectorStore.ids.addAll(List.of(1L, 2L, 3L));

        IndexConsistencyService.Report report = service.check(false);

        assertTrue(report.supported());
        assertEquals(0, report.missing());
        assertEquals(0, report.orphans());
        assertTrue(vectorStore.added.isEmpty());
    }

    @Test
    void detectsMissingAndOrphanWithoutRepair() {
        mockChunks(1L, 2L, 3L);
        vectorStore.ids.addAll(List.of(1L, 3L, 99L));

        IndexConsistencyService.Report report = service.check(false);

        assertEquals(List.of(2L), report.missingSample());
        assertEquals(List.of(99L), report.orphanSample());
        assertEquals(0, report.repaired());
        assertTrue(vectorStore.added.isEmpty());
        assertTrue(vectorStore.removed.isEmpty());
    }

    @Test
    void repairRebuildsMissingAndDeletesOrphans() {
        mockChunks(1L, 2L, 3L);
        vectorStore.ids.addAll(List.of(1L, 3L, 99L));
        DocChunk chunk2 = chunk(2L, 10L);
        when(chunkMapper.selectBatchIds(any())).thenReturn(List.of(chunk2));
        DocumentDoc document = new DocumentDoc();
        document.setId(10L);
        document.setFileName("03_数据安全与权限管理规范.md");
        document.setTenantId("east");
        when(documentMapper.selectList(any())).thenReturn(List.of(document));

        IndexConsistencyService.Report report = service.check(true);

        assertEquals(1, report.repaired());
        assertEquals(1, report.removed());
        assertEquals(1, vectorStore.added.size());
        assertEquals(2L, vectorStore.added.get(0).chunkId());
        assertEquals("03_数据安全与权限管理规范.md", vectorStore.added.get(0).fileName());
        assertEquals(List.of(99L), vectorStore.removed);
        assertTrue(vectorStore.ids.contains(2L));
        assertFalse(vectorStore.ids.contains(99L));
    }

    @Test
    void purgesChunksOfDeletedDocument() {
        mockChunks(1L, 2L);
        vectorStore.ids.addAll(List.of(1L, 2L));
        DocumentDoc other = new DocumentDoc();
        other.setId(99L);
        when(documentMapper.selectList(any())).thenReturn(List.of(other));

        IndexConsistencyService.Report report = service.check(true);

        assertEquals(1, report.orphanChunkDocs());
        assertEquals(2, report.purgedChunks());
        verify(chunkMapper).delete(any(Wrapper.class));
        assertTrue(vectorStore.removed.isEmpty());
    }

    @Test
    void unsupportedStoreSkipsCheck() {
        vectorStore.supported = false;

        IndexConsistencyService.Report report = service.check(true);

        assertFalse(report.supported());
        verify(chunkMapper, never()).selectList(any());
    }

    private void mockChunks(Long... ids) {
        List<DocChunk> chunks = new ArrayList<>();
        for (Long id : ids) {
            DocChunk chunk = new DocChunk();
            chunk.setId(id);
            chunk.setDocId(10L);
            chunk.setChunkIndex(id.intValue());
            chunk.setContent("切片正文 " + id);
            chunk.setSectionTitle("第一章");
            chunk.setTenantId("east");
            chunk.setEnabled(true);
            chunks.add(chunk);
        }
        when(chunkMapper.selectList(any(Wrapper.class))).thenReturn(chunks);
    }

    private static DocChunk chunk(Long id, Long docId) {
        DocChunk chunk = new DocChunk();
        chunk.setId(id);
        chunk.setDocId(docId);
        chunk.setChunkIndex(1);
        chunk.setContent("切片正文 " + id);
        chunk.setSectionTitle("第一章");
        chunk.setTenantId("east");
        chunk.setEnabled(true);
        return chunk;
    }

    /** 只实现巡检用到的方法，避免为测试引入真实向量库 */
    private static class FakeVectorStore implements VectorStore {
        final Set<Long> ids = new LinkedHashSet<>();
        final List<ChunkVector> added = new ArrayList<>();
        final List<Long> removed = new ArrayList<>();
        boolean supported = true;

        @Override
        public void addAll(Collection<ChunkVector> vectors) {
            for (ChunkVector vector : vectors) {
                added.add(vector);
                ids.add(vector.chunkId());
            }
        }

        @Override
        public void removeByDocId(Long docId) {
            ids.clear();
        }

        @Override
        public void clear() {
            ids.clear();
        }

        @Override
        public int size() {
            return ids.size();
        }

        @Override
        public List<ScoredChunk> search(float[] query, int topK, double minScore, String tenantId) {
            return List.of();
        }

        @Override
        public void removeByChunkIds(Collection<Long> chunkIds) {
            for (Long id : chunkIds) {
                removed.add(id);
                ids.remove(id);
            }
        }

        @Override
        public List<Long> ids() {
            return supported ? new ArrayList<>(ids) : null;
        }
    }
}
