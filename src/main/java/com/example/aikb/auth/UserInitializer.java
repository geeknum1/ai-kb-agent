package com.example.aikb.auth;

import com.example.aikb.config.AuthProperties;
import com.example.aikb.mapper.SysUserMapper;
import com.example.aikb.model.entity.SysUser;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 首次启动且用户表为空时创建管理员与演示账号；已有用户时不做任何修改。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserInitializer implements ApplicationRunner {

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuthProperties authProperties;

    @Override
    public void run(ApplicationArguments args) {
        if (sysUserMapper.selectCount(null) > 0) {
            return;
        }
        createUser("admin", authProperties.getAdminPassword(), "系统管理员", "east", AuthUser.ROLE_ADMIN);
        createUser("demo", authProperties.getDemoPassword(), "演示用户", "east", "USER");
        log.warn("已初始化默认账号 admin / demo，请尽快修改默认密码或接入企业账号体系");
    }

    private void createUser(String username, String rawPassword, String displayName, String tenantId, String role) {
        SysUser user = new SysUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        user.setDisplayName(displayName);
        user.setTenantId(tenantId);
        user.setRole(role);
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());
        user.setUpdateTime(LocalDateTime.now());
        sysUserMapper.insert(user);
        log.info("初始化账号：{}（{}）", username, role);
    }
}
