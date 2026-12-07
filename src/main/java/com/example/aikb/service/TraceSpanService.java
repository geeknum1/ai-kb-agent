package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.mapper.TraceSpanMapper;
import com.example.aikb.model.entity.TraceSpan;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 轻量追踪：把一次请求拆成若干段（网关/AI/工具）落库，按 traceId 查时间线。
 *
 * <p>为什么不用 OTel：本项目的排障问题集中在"这一跳花了多久"，
 * 一张表 + 一个查询接口就能回答；引 SDK、跑 collector、配 exporter 的运维成本远高于收益。
 * 如果后续要接 Langfuse/OTel，这张表和 span 命名可以原样映射过去。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TraceSpanService {

    public static final String SERVICE_BUSINESS = "business";

    private final TraceSpanMapper mapper;

    /** 记录一段耗时；写库失败不影响主流程。 */
    public void record(String traceId, String service, String name, long startEpochMs,
                       long durationMs, boolean success, String attrs) {
        if (traceId == null || traceId.isBlank() || "-".equals(traceId)) {
            return;
        }
        TraceSpan span = new TraceSpan();
        span.setTraceId(traceId);
        span.setService(service);
        span.setName(name);
        span.setStartEpochMs(startEpochMs);
        span.setDurationMs((int) Math.max(0, Math.min(Integer.MAX_VALUE, durationMs)));
        span.setStatus(success ? "OK" : "ERROR");
        span.setAttrs(attrs == null ? null : attrs.substring(0, Math.min(attrs.length(), 500)));
        span.setCreateTime(LocalDateTime.now());
        try {
            mapper.insert(span);
        } catch (Exception e) {
            log.warn("trace span 写入失败 trace={} name={}：{}", traceId, name, e.getMessage());
        }
    }

    /** 用当前请求的 traceId 记录一段业务侧耗时。 */
    public void recordCurrent(String name, long startEpochMs, long durationMs, boolean success, String attrs) {
        record(MDC.get("traceId"), SERVICE_BUSINESS, name, startEpochMs, durationMs, success, attrs);
    }

    /** 按 traceId 返回时间线，offsetMs 相对第一个 span。 */
    public List<Map<String, Object>> timeline(String traceId) {
        List<TraceSpan> spans = mapper.selectList(new LambdaQueryWrapper<TraceSpan>()
                .eq(TraceSpan::getTraceId, traceId)
                .orderByAsc(TraceSpan::getStartEpochMs)
                .last("LIMIT 200"));
        if (spans.isEmpty()) {
            return List.of();
        }
        long base = spans.get(0).getStartEpochMs() == null ? 0L : spans.get(0).getStartEpochMs();
        List<Map<String, Object>> rows = new ArrayList<>(spans.size());
        for (TraceSpan span : spans) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("service", span.getService());
            row.put("name", span.getName());
            row.put("offsetMs", (span.getStartEpochMs() == null ? base : span.getStartEpochMs()) - base);
            row.put("durationMs", span.getDurationMs());
            row.put("status", span.getStatus());
            row.put("attrs", span.getAttrs());
            rows.add(row);
        }
        return rows;
    }

    /** 最近若干条 trace 的概要，用于不知道 traceId 时先找一条。 */
    public List<Map<String, Object>> recent(int limit) {
        int size = Math.max(1, Math.min(limit, 200));
        List<TraceSpan> spans = mapper.selectList(new LambdaQueryWrapper<TraceSpan>()
                .orderByDesc(TraceSpan::getStartEpochMs)
                .last("LIMIT " + (size * 8)));
        Map<String, long[]> grouped = new LinkedHashMap<>();
        for (TraceSpan span : spans) {
            long start = span.getStartEpochMs() == null ? 0L : span.getStartEpochMs();
            long[] range = grouped.computeIfAbsent(span.getTraceId(), k -> new long[]{start, start});
            range[0] = Math.min(range[0], start);
            range[1] = Math.max(range[1], start + (span.getDurationMs() == null ? 0 : span.getDurationMs()));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        grouped.entrySet().stream()
                .sorted(Comparator.comparingLong((Map.Entry<String, long[]> e) -> e.getValue()[0]).reversed())
                .limit(size)
                .forEach(e -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("traceId", e.getKey());
                    row.put("startEpochMs", e.getValue()[0]);
                    row.put("totalMs", e.getValue()[1] - e.getValue()[0]);
                    rows.add(row);
                });
        return rows;
    }
}
