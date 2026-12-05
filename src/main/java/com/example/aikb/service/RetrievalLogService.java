package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.mapper.RetrievalLogMapper;
import com.example.aikb.model.entity.RetrievalLog;
import com.example.aikb.rag.Reranker;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 检索日志：记录每次召回的问题、命中切片与打分，便于回溯和调参。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RetrievalLogService {

    private static final int MAX_SOURCES = 10;

    private final RetrievalLogMapper retrievalLogMapper;
    private final ObjectMapper objectMapper;
    private final com.example.aikb.rag.PiiMasker piiMasker;

    public void record(String requestId, String scene, Long appId, Long kbId, String tenantId,
                       String userId, String question, List<Reranker.RankedChunk> hits, long elapsedMs) {
        try {
            RetrievalLog entity = new RetrievalLog();
            entity.setRequestId(requestId);
            entity.setScene(scene);
            entity.setAppId(appId);
            entity.setKbId(kbId);
            entity.setTenantId(tenantId);
            entity.setUserId(userId);
            // 问题可能带手机号、身份证，长期留存前先脱敏；排障按 chunkId 回原文
            entity.setQuestion(truncate(piiMasker.mask(question), 500));
            entity.setHitCount(hits == null ? 0 : hits.size());
            entity.setTopScore(hits == null || hits.isEmpty() ? null : round(hits.get(0).score()));
            entity.setElapsedMs((int) Math.min(Integer.MAX_VALUE, Math.max(0, elapsedMs)));
            entity.setSources(toSourcesJson(hits));
            entity.setCreateTime(LocalDateTime.now());
            retrievalLogMapper.insert(entity);
        } catch (Exception e) {
            log.warn("检索日志写入失败：{}", e.getMessage());
        }
    }

    public List<RetrievalLog> recent(int limit, Long appId) {
        LambdaQueryWrapper<RetrievalLog> wrapper = new LambdaQueryWrapper<>();
        if (appId != null) {
            wrapper.eq(RetrievalLog::getAppId, appId);
        }
        wrapper.orderByDesc(RetrievalLog::getId).last("LIMIT " + Math.max(1, Math.min(limit, 200)));
        return retrievalLogMapper.selectList(wrapper);
    }

    private String toSourcesJson(List<Reranker.RankedChunk> hits) {
        if (hits == null || hits.isEmpty()) {
            return "[]";
        }
        List<Map<String, Object>> sources = new ArrayList<>();
        for (Reranker.RankedChunk hit : hits.subList(0, Math.min(MAX_SOURCES, hits.size()))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chunkId", hit.chunk().chunkId());
            item.put("docId", hit.chunk().docId());
            item.put("fileName", truncate(hit.chunk().fileName(), 128));
            item.put("score", round(hit.score()));
            item.put("semantic", round(hit.semanticScore()));
            item.put("lexical", round(hit.lexicalScore()));
            sources.add(item);
        }
        try {
            return objectMapper.writeValueAsString(sources);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static double round(double value) {
        return Math.round(value * 10000D) / 10000D;
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
