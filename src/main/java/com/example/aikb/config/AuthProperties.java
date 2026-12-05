package com.example.aikb.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 鉴权配置：JWT 签名与默认账号初始化。
 */
@Data
@ConfigurationProperties(prefix = "app.auth")
public class AuthProperties {

    /** HS256 签名密钥，至少 32 字节；生产通过 JWT_SECRET 覆盖 */
    private String jwtSecret = "dev-only-secret-change-me-32bytes!";
    /** 令牌有效期（分钟） */
    private long expireMinutes = 120;
    private String issuer = "ai-kb-agent";
    /** 用户表为空时，初始化管理员的密码 */
    private String adminPassword = "admin123";
    /** 用户表为空时，初始化演示账号的密码 */
    private String demoPassword = "demo123";
}
