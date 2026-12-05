package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.rag.ChunkVector;
import com.example.aikb.rag.ScoredChunk;
import com.example.aikb.rag.TextTokenizer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 关键词召回：优先走 MySQL 中文 ngram 全文索引，索引不可用时回退应用层 BM25。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class KeywordRecallService {

    private static final int MAX_SCAN = 5000;
    private static final double K1 = 1.2D;
    private static final double B = 0.75D;

    private static final Set<String> STOPWORDS = Set.of(
            "的", "了", "在", "是", "和", "与", "及", "有", "这", "那", "就", "也", "都", "而",
            "吗", "呢", "吧", "啊", "呀", "什", "么", "怎", "如", "何", "起", "里", "中", "被",
            "把", "对", "从", "到", "会", "能", "要", "可", "以", "之", "其", "或", "等", "些",
            "请", "我", "你", "他", "她", "它", "什么", "怎么", "如何", "为什么", "是否", "可以",
            "我们", "你们", "他们", "一个", "这个", "那个");

    private final DocChunkMapper docChunkMapper;
    private final DocumentDocMapper documentDocMapper;
    private final JdbcTemplate jdbcTemplate;

    /**
     * @param docIds null 表示不限制文档范围；空集合表示无可用文档
     */
    public List<ScoredChunk> recall(String query, int topN, String tenantId, List<Long> docIds) {
        if (docIds != null && docIds.isEmpty()) {
            return List.of();
        }
        List<ScoredChunk> fulltext = recallByFulltext(query, topN, tenantId, docIds);
        if (!fulltext.isEmpty()) {
            return fulltext;
        }
        return recallByBm25(query, topN, tenantId, docIds);
    }

    private List<ScoredChunk> recallByFulltext(String query, int topN, String tenantId, List<Long> docIds) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, doc_id, chunk_index, section_title, content, tenant_id "
                        + "FROM doc_chunk WHERE enabled = 1 AND tenant_id = ? "
                        + "AND MATCH(content) AGAINST (? IN NATURAL LANGUAGE MODE)");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(query);
        if (docIds != null) {
            sql.append(" AND doc_id IN (");
            for (int i = 0; i < docIds.size(); i++) {
                if (i > 0) {
                    sql.append(',');
                }
                sql.append('?');
                params.add(docIds.get(i));
            }
            sql.append(')');
        }
        sql.append(" ORDER BY MATCH(content) AGAINST (? IN NATURAL LANGUAGE MODE) DESC LIMIT ?");
        params.add(query);
        params.add(Math.max(1, topN));

        Map<Long, String> fileNames = loadFileNames(tenantId, docIds);
        List<ScoredChunk> hits = new ArrayList<>();
        try {
            jdbcTemplate.query(sql.toString(), resultSet -> {
                ChunkVector chunk = new ChunkVector(
                        resultSet.getLong("id"),
                        resultSet.getLong("doc_id"),
                        resultSet.getInt("chunk_index"),
                        fileNames.getOrDefault(resultSet.getLong("doc_id"), ""),
                        resultSet.getString("section_title"),
                        resultSet.getString("content"),
                        resultSet.getString("tenant_id"),
                        new float[0]);
                hits.add(new ScoredChunk(chunk, 0D));
            }, params.toArray());
        } catch (Exception e) {
            log.debug("全文索引召回不可用，回退 BM25：{}", e.getMessage());
            return List.of();
        }
        return hits;
    }

    private List<ScoredChunk> recallByBm25(String query, int topN, String tenantId, List<Long> docIds) {
        List<DocChunk> chunks = loadChunks(tenantId, docIds);
        if (chunks.isEmpty()) {
            return List.of();
        }
        List<String> queryTokens = new ArrayList<>();
        for (String token : TextTokenizer.distinctTokens(query)) {
            if (!STOPWORDS.contains(token)) {
                queryTokens.add(token);
            }
        }
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        Map<Long, Map<String, Integer>> tokenCounts = new HashMap<>(chunks.size());
        Map<Long, Integer> lengths = new HashMap<>(chunks.size());
        Map<String, Integer> documentFrequency = new HashMap<>();
        int totalLength = 0;
        for (DocChunk chunk : chunks) {
            Map<String, Integer> counts = new HashMap<>();
            for (String token : TextTokenizer.tokenize(chunk.getContent())) {
                counts.merge(token, 1, Integer::sum);
            }
            tokenCounts.put(chunk.getId(), counts);
            int length = counts.values().stream().mapToInt(Integer::intValue).sum();
            lengths.put(chunk.getId(), length);
            totalLength += length;
            for (String token : counts.keySet()) {
                documentFrequency.merge(token, 1, Integer::sum);
            }
        }
        double averageLength = Math.max(1D, (double) totalLength / chunks.size());

        Map<Long, Double> scores = new HashMap<>(chunks.size());
        for (DocChunk chunk : chunks) {
            Map<String, Integer> counts = tokenCounts.get(chunk.getId());
            int length = lengths.get(chunk.getId());
            double bm25 = 0D;
            for (String token : queryTokens) {
                int tf = counts.getOrDefault(token, 0);
                if (tf <= 0) {
                    continue;
                }
                int df = documentFrequency.getOrDefault(token, 0);
                double idf = Math.log(1D + (chunks.size() - df + 0.5D) / (df + 0.5D));
                bm25 += idf * (tf * (K1 + 1D)) / (tf + K1 * (1D - B + B * length / averageLength));
            }
            if (bm25 > 0) {
                scores.put(chunk.getId(), bm25);
            }
        }
        if (scores.isEmpty()) {
            return List.of();
        }

        Map<Long, String> fileNames = loadFileNames(tenantId, docIds);
        return chunks.stream()
                .filter(chunk -> scores.containsKey(chunk.getId()))
                .sorted(Comparator.comparingDouble((DocChunk chunk) -> scores.get(chunk.getId())).reversed())
                .limit(Math.max(1, topN))
                .map(chunk -> new ScoredChunk(toVector(chunk, fileNames.get(chunk.getDocId())), 0D))
                .toList();
    }

    private List<DocChunk> loadChunks(String tenantId, List<Long> docIds) {
        LambdaQueryWrapper<DocChunk> wrapper = new LambdaQueryWrapper<DocChunk>()
                .eq(DocChunk::getTenantId, tenantId)
                .eq(DocChunk::getEnabled, true)
                .select(DocChunk::getId, DocChunk::getDocId, DocChunk::getChunkIndex,
                        DocChunk::getSectionTitle, DocChunk::getContent, DocChunk::getTenantId);
        if (docIds != null) {
            wrapper.in(DocChunk::getDocId, docIds);
        }
        wrapper.orderByAsc(DocChunk::getId).last("LIMIT " + MAX_SCAN);
        return docChunkMapper.selectList(wrapper);
    }

    private Map<Long, String> loadFileNames(String tenantId, List<Long> docIds) {
        LambdaQueryWrapper<DocumentDoc> wrapper = new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getTenantId, tenantId)
                .select(DocumentDoc::getId, DocumentDoc::getFileName);
        if (docIds != null) {
            wrapper.in(DocumentDoc::getId, docIds);
        }
        Map<Long, String> result = new HashMap<>();
        for (DocumentDoc doc : documentDocMapper.selectList(wrapper)) {
            result.put(doc.getId(), doc.getFileName());
        }
        return result;
    }

    private static ChunkVector toVector(DocChunk chunk, String fileName) {
        return new ChunkVector(chunk.getId(), chunk.getDocId(), chunk.getChunkIndex(),
                fileName == null ? "" : fileName, chunk.getSectionTitle(), chunk.getContent(),
                chunk.getTenantId(), new float[0]);
    }
}
