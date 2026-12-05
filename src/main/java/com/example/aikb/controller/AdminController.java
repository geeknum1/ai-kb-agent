package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.model.entity.AuditLog;
import com.example.aikb.model.entity.RetrievalLog;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.LlmUsageService;
import com.example.aikb.service.RetrievalLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final LlmUsageService llmUsageService;
    private final AuditService auditService;
    private final RetrievalLogService retrievalLogService;

    @GetMapping("/stats/today")
    public Result<LlmUsageService.TodayStats> today() {
        auditService.record(AuditService.ADMIN_STATS_QUERY, "today", null, true);
        return Result.ok(llmUsageService.todayStats());
    }

    @GetMapping("/quota")
    public Result<LlmUsageService.UsageSnapshot> quota(@RequestParam("userId") String userId) {
        auditService.record(AuditService.ADMIN_QUOTA_QUERY, userId, null, true);
        return Result.ok(llmUsageService.snapshot(userId));
    }

    @GetMapping("/retrieval")
    public Result<List<RetrievalLog>> retrieval(
            @RequestParam(value = "appId", required = false) Long appId,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Result.ok(retrievalLogService.recent(limit, appId));
    }

    @GetMapping("/audit")
    public Result<List<AuditLog>> audit(@RequestParam(value = "action", required = false) String action,
                                        @RequestParam(value = "userId", required = false) String userId,
                                        @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return Result.ok(auditService.recent(action, userId, limit));
    }
}
