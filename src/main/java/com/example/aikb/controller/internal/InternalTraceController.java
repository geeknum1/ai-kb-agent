package com.example.aikb.controller.internal;

import com.example.aikb.common.Result;
import com.example.aikb.service.TraceSpanService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * AI 服务把本地采集的 span 批量回传，统一落到业务库，保证一个 traceId 能查到全链路。
 * 只走 /internal/** 内部令牌，失败不影响 AI 侧响应（AI 侧本身就是异步上报）。
 */
@Slf4j
@RestController
@RequestMapping("/internal/trace")
@RequiredArgsConstructor
public class InternalTraceController {

    private final TraceSpanService traceSpanService;

    @PostMapping("/spans")
    public Result<String> report(@RequestBody Map<String, Object> body) {
        String traceId = body.get("traceId") == null ? null : String.valueOf(body.get("traceId"));
        Object rawSpans = body.get("spans");
        if (traceId == null || !(rawSpans instanceof List<?> spans)) {
            return Result.ok("ignored");
        }
        int stored = 0;
        for (Object item : spans) {
            if (!(item instanceof Map<?, ?> span)) {
                continue;
            }
            boolean success = !"ERROR".equalsIgnoreCase(str(span.get("status"), "OK"));
            traceSpanService.record(traceId,
                    str(span.get("service"), "ai"),
                    str(span.get("name"), "unknown"),
                    longValue(span.get("startEpochMs"), 0L),
                    longValue(span.get("durationMs"), 0L),
                    success,
                    str(span.get("attrs"), null));
            stored++;
        }
        log.info("收到 span 上报 trace={} count={}", traceId, stored);
        return Result.ok("ok:" + stored);
    }

    private static String str(Object value, String fallback) {
        if (value == null) {
            return fallback;
        }
        String text = String.valueOf(value);
        return text.isEmpty() ? fallback : text;
    }

    private static long longValue(Object value, long fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
