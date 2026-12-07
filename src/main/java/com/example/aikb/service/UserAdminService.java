package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.SysUserMapper;
import com.example.aikb.model.dto.PageResult;
import com.example.aikb.model.dto.UserAdminVO;
import com.example.aikb.model.dto.UserCreateRequest;
import com.example.aikb.model.dto.UserPasswordResetRequest;
import com.example.aikb.model.dto.UserUpdateRequest;
import com.example.aikb.model.entity.SysUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 账号管理：管理员全局管理用户，支持查询、创建、编辑、重置密码与启停用。
 * 不提供删除，避免误删导致审计与历史数据失去归属。
 */
@Service
@RequiredArgsConstructor
public class UserAdminService {

    private static final Set<String> ROLES = Set.of(AuthUser.ROLE_ADMIN, "USER");
    private static final int MAX_PAGE_SIZE = 100;

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public PageResult<UserAdminVO> page(long page, long size, String keyword,
                                        String tenantId, String role, Integer status) {
        long current = Math.max(1, page);
        long pageSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        String search = trimToNull(keyword);
        if (search != null) {
            wrapper.and(w -> w.like(SysUser::getUsername, search)
                    .or().like(SysUser::getDisplayName, search));
        }
        String tenant = trimToNull(tenantId);
        if (tenant != null) {
            wrapper.eq(SysUser::getTenantId, tenant);
        }
        String normalizedRole = normalizeRole(role, false);
        if (normalizedRole != null) {
            wrapper.eq(SysUser::getRole, normalizedRole);
        }
        if (status != null) {
            wrapper.eq(SysUser::getStatus, status);
        }
        wrapper.orderByDesc(SysUser::getId);

        Page<SysUser> result = sysUserMapper.selectPage(new Page<>(current, pageSize), wrapper);
        List<UserAdminVO> records = result.getRecords().stream().map(this::toVO).toList();
        return new PageResult<>(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    public UserAdminVO create(UserCreateRequest request) {
        String username = request.username().trim();
        long exists = sysUserMapper.selectCount(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (exists > 0) {
            throw new BizException(409, "用户名已存在：" + username);
        }
        String role = normalizeRole(request.role(), true);

        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setDisplayName(displayName(request.displayName(), username));
        user.setTenantId(request.tenantId().trim());
        user.setRole(role);
        user.setDept(normalizeDept(request.dept()));
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        sysUserMapper.insert(user);

        auditService.record(AuditService.USER_CREATE, String.valueOf(user.getId()),
                "username=" + username + ", tenant=" + user.getTenantId() + ", role=" + role, true);
        return toVO(user);
    }

    public UserAdminVO update(Long id, UserUpdateRequest request) {
        SysUser user = requireUser(id);
        String role = normalizeRole(request.role(), true);
        String tenantId = request.tenantId().trim();

        AuthUser current = AuthContext.require();
        boolean self = current.userId() != null && current.userId().equals(id);
        if (self && !AuthUser.ROLE_ADMIN.equals(role)) {
            throw new BizException(400, "不能取消自己的管理员角色");
        }
        if (self && !tenantId.equals(user.getTenantId())) {
            throw new BizException(400, "不能修改自己的租户");
        }

        String before = "role=" + user.getRole() + ", tenant=" + user.getTenantId()
                + ", displayName=" + user.getDisplayName();
        user.setDisplayName(displayName(request.displayName(), user.getUsername()));
        user.setRole(role);
        user.setTenantId(tenantId);
        user.setDept(normalizeDept(request.dept()));
        user.setUpdateTime(LocalDateTime.now());
        sysUserMapper.updateById(user);

        auditService.record(AuditService.USER_UPDATE, String.valueOf(id), before, true);
        return toVO(user);
    }

    public void resetPassword(Long id, UserPasswordResetRequest request) {
        SysUser user = requireUser(id);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setUpdateTime(LocalDateTime.now());
        sysUserMapper.updateById(user);
        auditService.record(AuditService.USER_RESET_PASSWORD, String.valueOf(id),
                "username=" + user.getUsername(), true);
    }

    public UserAdminVO changeStatus(Long id, Integer status) {
        SysUser user = requireUser(id);
        AuthUser current = AuthContext.require();
        if (current.userId() != null && current.userId().equals(id) && status == 0) {
            throw new BizException(400, "不能禁用当前登录账号");
        }
        user.setStatus(status);
        user.setUpdateTime(LocalDateTime.now());
        sysUserMapper.updateById(user);
        auditService.record(AuditService.USER_STATUS_CHANGE, String.valueOf(id),
                "username=" + user.getUsername() + ", status=" + status, true);
        return toVO(user);
    }

    private SysUser requireUser(Long id) {
        if (id == null) {
            throw new BizException(400, "用户 ID 不能为空");
        }
        SysUser user = sysUserMapper.selectById(id);
        if (user == null) {
            throw new BizException(404, "用户不存在：" + id);
        }
        return user;
    }

    private static String normalizeRole(String role, boolean required) {
        String value = trimToNull(role);
        if (value == null) {
            if (required) {
                throw new BizException(400, "角色不能为空");
            }
            return null;
        }
        String normalized = value.toUpperCase(Locale.ROOT);
        if (!ROLES.contains(normalized)) {
            throw new BizException(400, "角色只能是 ADMIN 或 USER");
        }
        return normalized;
    }

    private static String normalizeDept(String dept) {
        String value = trimToNull(dept);
        if (value == null) {
            return null;
        }
        if (value.length() > 64) {
            throw new BizException(400, "部门长度不能超过 64");
        }
        return value;
    }

    private static String displayName(String value, String fallback) {
        String trimmed = trimToNull(value);
        return trimmed == null ? fallback : trimmed;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private UserAdminVO toVO(SysUser user) {
        return new UserAdminVO(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getTenantId(), user.getRole(), user.getDept(), user.getStatus(),
                user.getCreateTime(), user.getUpdateTime());
    }
}
