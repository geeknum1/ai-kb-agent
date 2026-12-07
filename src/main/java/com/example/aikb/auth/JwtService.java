package com.example.aikb.auth;

import com.example.aikb.config.AuthProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发与校验（HS256）。令牌只携带身份与租户，不保存服务端会话。
 */
@Component
public class JwtService {

    private final SecretKey key;
    private final AuthProperties properties;

    public JwtService(AuthProperties properties) {
        this.properties = properties;
        byte[] secret = properties.getJwtSecret() == null
                ? new byte[0]
                : properties.getJwtSecret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalStateException("app.auth.jwt-secret 至少需要 32 字节");
        }
        this.key = Keys.hmacShaKeyFor(secret);
    }

    public String create(AuthUser user) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + properties.getExpireMinutes() * 60_000L);
        return Jwts.builder()
                .subject(String.valueOf(user.userId()))
                .claim("uid", user.userId())
                .claim("username", user.username())
                .claim("displayName", user.displayName())
                .claim("tenantId", user.tenantId())
                .claim("role", user.role())
                .claim("dept", user.dept())
                .issuer(properties.getIssuer())
                .issuedAt(now)
                .expiration(expiry)
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    public AuthUser parse(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(properties.getIssuer())
                .build()
                .parseSignedClaims(token)
                .getPayload();
        Number uid = claims.get("uid", Number.class);
        return new AuthUser(
                uid == null ? null : uid.longValue(),
                claims.get("username", String.class),
                claims.get("displayName", String.class),
                claims.get("tenantId", String.class),
                claims.get("role", String.class),
                claims.get("dept", String.class));
    }

    public long expiresInSeconds() {
        return properties.getExpireMinutes() * 60L;
    }
}
