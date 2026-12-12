package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.RequestId;
import com.example.aikb.mapper.AuditLogMapper;
import com.example.aikb.model.dto.PageResult;
import com.example.aikb.model.entity.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审计日志：记录登录、管理操作与文档删除等关键动作。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuditService {

    public static final String LOGIN_SUCCESS = "LOGIN_SUCCESS";
    public static final String LOGIN_FAILED = "LOGIN_FAILED";
    public static final String DOC_DELETE = "DOC_DELETE";
    public static final String DOC_DEDUP = "DOC_DEDUP";
    public static final String DOC_ACL_UPDATE = "DOC_ACL_UPDATE";
    public static final String DOC_ACL_QUERY = "DOC_ACL_QUERY";
    public static final String ADMIN_STATS_QUERY = "ADMIN_STATS_QUERY";
    public static final String ADMIN_QUOTA_QUERY = "ADMIN_QUOTA_QUERY";
    public static final String ADMIN_QUOTA_UPDATE = "ADMIN_QUOTA_UPDATE";
    public static final String USER_CREATE = "USER_CREATE";
    public static final String USER_UPDATE = "USER_UPDATE";
    public static final String USER_RESET_PASSWORD = "USER_RESET_PASSWORD";
    public static final String USER_STATUS_CHANGE = "USER_STATUS_CHANGE";
    public static final String OPEN_API_CHAT = "OPEN_API_CHAT";
    public static final String APP_CREATE = "APP_CREATE";
    public static final String APP_UPDATE = "APP_UPDATE";
    public static final String APP_STATUS_CHANGE = "APP_STATUS_CHANGE";
    public static final String APP_DELETE = "APP_DELETE";
    public static final String APP_ROTATE_KEY = "APP_ROTATE_KEY";
    public static final String KB_CREATE = "KB_CREATE";
    public static final String KB_UPDATE = "KB_UPDATE";
    public static final String KB_DELETE = "KB_DELETE";
    public static final String CHUNK_UPDATE = "CHUNK_UPDATE";
    public static final String CHUNK_STATUS_CHANGE = "CHUNK_STATUS_CHANGE";
    public static final String DOC_UPLOAD = "DOC_UPLOAD";
    public static final String CHAT_ASK = "CHAT_ASK";
    public static final String ORDER_CREATE = "ORDER_CREATE";
    public static final String ORDER_PAY = "ORDER_PAY";
    public static final String ORDER_SHIP = "ORDER_SHIP";
    public static final String ORDER_COMPLETE = "ORDER_COMPLETE";
    public static final String ORDER_CANCEL = "ORDER_CANCEL";
    public static final String AFTER_SALE_CREATE = "AFTER_SALE_CREATE";
    public static final String AFTER_SALE_APPROVE = "AFTER_SALE_APPROVE";
    public static final String AFTER_SALE_REJECT = "AFTER_SALE_REJECT";
    public static final String APPROVAL_CREATE = "APPROVAL_CREATE";
    public static final String APPROVAL_APPROVE = "APPROVAL_APPROVE";
    public static final String APPROVAL_REJECT = "APPROVAL_REJECT";
    public static final String PRODUCT_CREATE = "PRODUCT_CREATE";
    public static final String PRODUCT_UPDATE = "PRODUCT_UPDATE";
    public static final String PRODUCT_STATUS_CHANGE = "PRODUCT_STATUS_CHANGE";
    public static final String RULE_CREATE = "RULE_CREATE";
    public static final String RULE_UPDATE = "RULE_UPDATE";
    public static final String RULE_DELETE = "RULE_DELETE";
    public static final String CUSTOMER_CREATE = "CUSTOMER_CREATE";
    public static final String CUSTOMER_UPDATE = "CUSTOMER_UPDATE";

    private final AuditLogMapper auditLogMapper;

    /** 按当前登录用户记录审计日志。 */
    public void record(String action, String target, String detail, boolean success) {
        AuthUser user = AuthContext.get();
        record(user == null ? "anonymous" : user.username(),
                user == null ? null : user.tenantId(), action, target, detail, success);
    }

    /** 登录等尚未建立登录上下文的场景，显式传入用户名。 */
    public void record(String username, String tenantId, String action, String target,
                       String detail, boolean success) {
        AuditLog entity = new AuditLog();
        entity.setRequestId(RequestId.current());
        entity.setUserId(truncate(username, 64));
        entity.setTenantId(truncate(tenantId, 64));
        entity.setAction(action);
        entity.setTarget(truncate(target, 128));
        entity.setDetail(truncate((detail), 1000));
        entity.setIp(clientIp());
        entity.setSuccess(success ? 1 : 0);
        entity.setCreateTime(LocalDateTime.now());
        try {
            auditLogMapper.insert(entity);
        } catch (Exception e) {
            // 审计写入失败不影响主流程
            log.warn("审计日志写入失败：{}", e.getMessage());
        }
    }

    public List<AuditLog> recent(String action, String userId, int limit) {
        int size = Math.max(1, Math.min(limit, 200));
        LambdaQueryWrapper<AuditLog> wrapper = new LambdaQueryWrapper<AuditLog>()
                .orderByDesc(AuditLog::getCreateTime)
                .last("LIMIT " + size);
        if (action != null && !action.isBlank()) {
            wrapper.eq(AuditLog::getAction, action);
        }
        if (userId != null && !userId.isBlank()) {
            wrapper.eq(AuditLog::getUserId, userId);
        }
        return auditLogMapper.selectList(wrapper);
    }

    /**
     * 审计检索条件。tenantId 为空表示跨租户（仅管理员可用），否则限定在租户内。
     */
    public record Query(int page, int size, String action, String userId, Integer success,
                        LocalDateTime from, LocalDateTime to, String keyword, String tenantId) {
    }

    public PageResult<AuditLog> page(Query query) {
        int current = Math.max(1, query.page());
        int size = Math.max(1, Math.min(query.size(), 200));
        LambdaQueryWrapper<AuditLog> wrapper = baseWrapper(query.tenantId())
                .eq(notBlank(query.action()), AuditLog::getAction, query.action())
                .eq(notBlank(query.userId()), AuditLog::getUserId, query.userId())
                .eq(query.success() != null, AuditLog::getSuccess, query.success())
                .ge(query.from() != null, AuditLog::getCreateTime, query.from())
                .le(query.to() != null, AuditLog::getCreateTime, query.to())
                .and(notBlank(query.keyword()), w -> w.like(AuditLog::getTarget, query.keyword())
                        .or().like(AuditLog::getDetail, query.keyword())
                        .or().like(AuditLog::getUserId, query.keyword())
                        .or().like(AuditLog::getRequestId, query.keyword()))
                .orderByDesc(AuditLog::getCreateTime)
                .orderByDesc(AuditLog::getId);
        Page<AuditLog> result = auditLogMapper.selectPage(new Page<>(current, size), wrapper);
        return new PageResult<>(result.getRecords(), result.getTotal(), current, size);
    }

    /** 概览指标：总量、今日量、今日失败量、动作类型数。 */
    public Map<String, Object> summary(String tenantId) {
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        long total = auditLogMapper.selectCount(baseWrapper(tenantId));
        long today = auditLogMapper.selectCount(baseWrapper(tenantId)
                .ge(AuditLog::getCreateTime, todayStart));
        long failedToday = auditLogMapper.selectCount(baseWrapper(tenantId)
                .ge(AuditLog::getCreateTime, todayStart)
                .eq(AuditLog::getSuccess, 0));
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("total", total);
        view.put("today", today);
        view.put("failedToday", failedToday);
        view.put("actionCount", actions(tenantId).size());
        return view;
    }

    /** 动作类型及条数，用于筛选下拉。 */
    public List<Map<String, Object>> actions(String tenantId) {
        QueryWrapper<AuditLog> wrapper = new QueryWrapper<AuditLog>()
                .select("action AS action", "COUNT(*) AS count")
                .eq(notBlank(tenantId), "tenant_id", tenantId)
                .groupBy("action")
                .orderByDesc("count");
        return auditLogMapper.selectMaps(wrapper);
    }

    private static LambdaQueryWrapper<AuditLog> baseWrapper(String tenantId) {
        return new LambdaQueryWrapper<AuditLog>().eq(notBlank(tenantId), AuditLog::getTenantId, tenantId);
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String clientIp() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        HttpServletRequest request = attributes.getRequest();
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return truncate(forwarded.split(",")[0].trim(), 64);
        }
        String realIp = request.getHeader("X-Real-IP");
        if (realIp != null && !realIp.isBlank()) {
            return truncate(realIp, 64);
        }
        return truncate(request.getRemoteAddr(), 64);
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
