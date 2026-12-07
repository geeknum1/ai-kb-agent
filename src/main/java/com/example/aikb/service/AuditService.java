package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.RequestId;
import com.example.aikb.mapper.AuditLogMapper;
import com.example.aikb.model.entity.AuditLog;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;
import java.util.List;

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
