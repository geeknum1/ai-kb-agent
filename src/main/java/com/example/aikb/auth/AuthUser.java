package com.example.aikb.auth;

import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * 当前登录用户：身份信息全部来自 JWT，业务层不再信任请求体里的 userId/tenantId。
 */
public record AuthUser(Long userId, String username, String displayName, String tenantId, String role,
                       String dept) {

    public static final String ROLE_ADMIN = "ADMIN";

    @JsonIgnore
    public boolean isAdmin() {
        return ROLE_ADMIN.equalsIgnoreCase(role);
    }
}
