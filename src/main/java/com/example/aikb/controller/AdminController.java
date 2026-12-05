package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.model.entity.AuditLog;
import com.example.aikb.model.entity.RetrievalLog;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.DocAclService;
import com.example.aikb.service.IndexConsistencyService;
import com.example.aikb.service.LlmUsageService;
import com.example.aikb.service.RetrievalLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final IndexConsistencyService indexConsistencyService;
    private final DocAclService docAclService;

    /** 文档授权查询：受限文档只对列出的 USER/ROLE 可见 */
    @GetMapping("/doc/{docId}/acl")
    public Result<DocAclService.AclView> documentAcl(@PathVariable("docId") Long docId) {
        auditService.record(AuditService.DOC_ACL_QUERY, "doc:" + docId, null, true);
        return Result.ok(docAclService.view(docId));
    }

    /** 覆盖式更新文档授权；传空数组即恢复「租户内默认可见」。仅 ADMIN 可调用 */
    @PutMapping("/doc/{docId}/acl")
    public Result<DocAclService.AclView> replaceDocumentAcl(
            @PathVariable("docId") Long docId,
            @RequestBody AclRequest request) {
        return Result.ok(docAclService.replace(docId, request == null ? null : request.subjects()));
    }

    public record AclRequest(java.util.List<DocAclService.Subject> subjects) {
    }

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

    /**
     * 索引一致性巡检：MySQL 可用切片 vs 向量库。repair=true 时补建缺失向量并清理孤儿向量，
     * 属于写操作，单独走 POST 并在审计里留痕。
     */
    @GetMapping("/vector/consistency")
    public Result<IndexConsistencyService.Report> consistency() {
        auditService.record(AuditService.ADMIN_STATS_QUERY, "vector-consistency", null, true);
        return Result.ok(indexConsistencyService.check(false));
    }

    @PostMapping("/vector/consistency/repair")
    public Result<IndexConsistencyService.Report> repairConsistency() {
        IndexConsistencyService.Report report = indexConsistencyService.check(true);
        auditService.record(AuditService.ADMIN_STATS_QUERY,
                "vector-consistency-repair: missing=" + report.missing()
                        + ", orphan=" + report.orphans() + ", repaired=" + report.repaired()
                        + ", removed=" + report.removed(), null, true);
        return Result.ok(report);
    }
}
