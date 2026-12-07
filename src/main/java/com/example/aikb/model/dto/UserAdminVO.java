package com.example.aikb.model.dto;

import java.time.LocalDateTime;

/**
 * 账号管理视图：不返回密码哈希。
 */
public record UserAdminVO(Long id, String username, String displayName, String tenantId,
                          String role, String dept, Integer status,
                          LocalDateTime createTime, LocalDateTime updateTime) {
}
