package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.service.AiQuotaService;
import com.example.aikb.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 管理端：审计日志 + AI 配额策略。
 *
 * <p>文档级权限、检索日志、向量一致性巡检、LLM 用量明细已随知识库引擎迁移到独立 AI 服务，
 * 由 AI 服务 /api/admin/** 提供；这里保留"配额"因为它是业务约束（租户/套餐），
 * 真相必须在业务库，AI 侧只做快速失败。</p>
 */
@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AdminController {

    private final AuditService auditService;
    private final AiQuotaService quotaService;
    private final com.example.aikb.infra.AiClient aiClient;

    /**
     * 今日模型调用统计：明细（调用次数 / Token / 成本 / 场景 / 用户）在 AI 服务的 llm_usage_log，
     * 业务库不再持有该表，因此这里代理 AI 侧同名接口。
     */
    @GetMapping("/stats/today")
    public Result<?> statsToday() {
        AuthContext.require();
        return Result.ok(aiClient.todayStats());
    }

    /**
     * 单用户当日额度：真相仍在业务侧（{@link AiQuotaService} 的 Redis 计数 + 配额策略），
     * 字段名对齐前端 quota-grid（requests / requestLimit / tokens / tokenLimit）。
     */
    @GetMapping("/quota")
    public Result<?> quota(@RequestParam(value = "userId", required = false) String userId) {
        var user = AuthContext.require();
        String target = userId == null || userId.isBlank() ? user.username() : userId.trim();
        var view = quotaService.usageOf(user.tenantId(), target);
        return Result.ok(Map.of(
                "userId", target,
                "requests", view.requests(),
                "requestLimit", view.requestLimit(),
                "tokens", view.tokens(),
                "tokenLimit", view.tokenLimit(),
                "enabled", view.enabled()));
    }

    @GetMapping("/audit-logs")
    public Result<?> auditLogs(@RequestParam(value = "action", required = false) String action,
                               @RequestParam(value = "userId", required = false) String userId,
                               @RequestParam(value = "limit", defaultValue = "50") int limit) {
        AuthContext.require();
        return Result.ok(auditService.recent(action, userId, limit));
    }

    @GetMapping("/audit-logs/self")
    public Result<?> myAuditLogs(@RequestParam(value = "limit", defaultValue = "50") int limit) {
        String username = AuthContext.require().username();
        return Result.ok(auditService.recent(null, username, limit));
    }

    @GetMapping("/quota/policies")
    public Result<?> quotaPolicies() {
        AuthContext.require();
        auditService.record(AuditService.ADMIN_QUOTA_QUERY, "quota", "查询配额策略", true);
        return Result.ok(quotaService.listPolicies());
    }

    @GetMapping("/quota/usage")
    public Result<?> quotaUsage(@RequestParam(value = "tenantId", required = false) String tenantId,
                                @RequestParam(value = "userId", required = false) String userId) {
        AuthContext.require();
        return Result.ok(quotaService.usageOf(tenantId, userId));
    }

    @PutMapping("/quota/policies/{tenantId}")
    public Result<?> saveQuotaPolicy(@PathVariable String tenantId,
                                     @RequestBody Map<String, Object> body) {
        AuthContext.require();
        Integer requestLimit = intOrNull(body.get("dailyRequestLimit"));
        Integer tokenLimit = intOrNull(body.get("dailyTokenLimit"));
        Boolean enabled = body.get("enabled") == null ? null : Boolean.valueOf(String.valueOf(body.get("enabled")));
        var saved = quotaService.savePolicy(tenantId, requestLimit, tokenLimit, enabled);
        auditService.record(AuditService.ADMIN_QUOTA_UPDATE, tenantId,
                "requestLimit=" + saved.getDailyRequestLimit() + ",tokenLimit="
                        + saved.getDailyTokenLimit() + ",enabled=" + saved.getEnabled(), true);
        return Result.ok(saved);
    }

    private static Integer intOrNull(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
