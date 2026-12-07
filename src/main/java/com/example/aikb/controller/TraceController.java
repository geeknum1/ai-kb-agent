package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.service.TraceSpanService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 追踪查询：先 /recent 找一条 traceId，再看 /{traceId} 的分段耗时。
 */
@RestController
@RequestMapping("/api/admin/trace")
@RequiredArgsConstructor
public class TraceController {

    private final TraceSpanService traceSpanService;

    @GetMapping("/recent")
    public Result<List<Map<String, Object>>> recent(@RequestParam(value = "limit", defaultValue = "10") int limit) {
        return Result.ok(traceSpanService.recent(limit));
    }

    @GetMapping("/{traceId}")
    public Result<List<Map<String, Object>>> timeline(@PathVariable String traceId) {
        return Result.ok(traceSpanService.timeline(traceId));
    }
}
