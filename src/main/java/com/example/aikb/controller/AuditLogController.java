package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.Result;
import com.example.aikb.service.AuditService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;

/**
 * 审计日志查询：管理员可跨租户检索，普通用户只能看本租户。
 *
 * <p>与 /api/admin/audit-logs 的区别：后者只做简单 recent 抽样，本接口提供分页、
 * 成功/失败、时间范围与关键字过滤，以及概览指标和动作类型分布，供「审计日志」页面使用。</p>
 */
@RestController
@RequestMapping("/api/audit")
@RequiredArgsConstructor
public class AuditLogController {

    private static final int DEFAULT_SIZE = 20;

    private final AuditService auditService;

    @GetMapping("/logs")
    public Result<?> logs(@RequestParam(value = "page", defaultValue = "1") int page,
                          @RequestParam(value = "size", defaultValue = "" + DEFAULT_SIZE) int size,
                          @RequestParam(value = "action", required = false) String action,
                          @RequestParam(value = "userId", required = false) String userId,
                          @RequestParam(value = "success", required = false) Integer success,
                          @RequestParam(value = "from", required = false) String from,
                          @RequestParam(value = "to", required = false) String to,
                          @RequestParam(value = "keyword", required = false) String keyword,
                          @RequestParam(value = "tenantId", required = false) String tenantId) {
        AuthUser user = AuthContext.require();
        AuditService.Query query = new AuditService.Query(
                page, size, action, userId, success,
                startOfDay(from), endOfDay(to), keyword, scopeTenant(user, tenantId));
        return Result.ok(auditService.page(query));
    }

    @GetMapping("/summary")
    public Result<?> summary(@RequestParam(value = "tenantId", required = false) String tenantId) {
        AuthUser user = AuthContext.require();
        return Result.ok(auditService.summary(scopeTenant(user, tenantId)));
    }

    @GetMapping("/actions")
    public Result<?> actions(@RequestParam(value = "tenantId", required = false) String tenantId) {
        AuthUser user = AuthContext.require();
        return Result.ok(auditService.actions(scopeTenant(user, tenantId)));
    }

    /** 非管理员强制收敛到自己的租户，避免越权查看其他租户日志。 */
    private String scopeTenant(AuthUser user, String tenantId) {
        if (!user.isAdmin()) {
            return user.tenantId();
        }
        return tenantId == null || tenantId.isBlank() ? null : tenantId.trim();
    }

    private static LocalDateTime startOfDay(String date) {
        LocalDate parsed = parseDate(date);
        return parsed == null ? null : parsed.atStartOfDay();
    }

    private static LocalDateTime endOfDay(String date) {
        LocalDate parsed = parseDate(date);
        return parsed == null ? null : parsed.atTime(23, 59, 59);
    }

    private static LocalDate parseDate(String date) {
        if (date == null || date.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(date.trim());
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
