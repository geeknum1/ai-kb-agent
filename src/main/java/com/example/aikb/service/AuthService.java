package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.auth.JwtService;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.SysUserMapper;
import com.example.aikb.model.dto.LoginRequest;
import com.example.aikb.model.dto.LoginResponse;
import com.example.aikb.model.entity.SysUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;

    public LoginResponse login(LoginRequest request) {
        String username = request.username().trim();
        SysUser user = sysUserMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUsername, username));
        if (user == null || !passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            auditService.record(username, null, AuditService.LOGIN_FAILED, username, "用户名或密码错误", false);
            throw new BizException(401, "用户名或密码错误");
        }
        if (user.getStatus() == null || user.getStatus() != 1) {
            auditService.record(username, user.getTenantId(), AuditService.LOGIN_FAILED, username, "账号已禁用", false);
            throw new BizException(403, "账号已禁用，请联系管理员");
        }
        AuthUser authUser = toAuthUser(user);
        auditService.record(username, user.getTenantId(), AuditService.LOGIN_SUCCESS, username,
                "角色 " + user.getRole(), true);
        log.info("用户登录成功：{}，角色 {}，租户 {}", user.getUsername(), user.getRole(), user.getTenantId());
        return new LoginResponse(jwtService.create(authUser), jwtService.expiresInSeconds(), authUser);
    }

    public AuthUser currentUser() {
        return AuthContext.require();
    }

    private AuthUser toAuthUser(SysUser user) {
        return new AuthUser(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getTenantId(), user.getRole(), user.getDept());
    }
}
