package com.example.aikb.service.commerce;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiServiceProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 写操作（创建审批任务 / 创建退货单）的预览确认令牌。
 *
 * <p>Agent 先以 confirm=false 调用拿到预览与 token，用户确认后再以 confirm=true
 * 原样带回 token；令牌绑定 工具名 + 入参摘要 + 租户 + 操作人，有效期 5 分钟。</p>
 *
 * <p>兼容设计：会话记忆只保留纯文本，工具返回的 token 可能不会进入下一轮上下文，
 * 因此预览时会把令牌按「工具+入参摘要+租户+操作人」旁路缓存（Redis 优先，本地兜底），
 * confirm=true 时若未携带 token，则用同参数的最近一次预览令牌校验，校验通过后立即失效。
 * 安全性不变：仍然必须先真正预览过一次，且入参、租户、操作人、时效都校验。</p>
 */
@Slf4j
@Service
public class PreviewTokenService {

    private static final long TTL_MILLIS = 300_000L;
    private static final String KEY_PREFIX = "biz:preview:";

    private final byte[] key;
    private final StringRedisTemplate redis;
    private final Map<String, Long> localPreview = new ConcurrentHashMap<>();

    public PreviewTokenService(AiServiceProperties properties,
                               ObjectProvider<StringRedisTemplate> redisProvider) {
        this.key = ("preview:" + properties.getToken()).getBytes(StandardCharsets.UTF_8);
        this.redis = redisProvider.getIfAvailable();
    }

    public String issue(String tool, String payload, String tenantId, String operator) {
        String ts = String.valueOf(System.currentTimeMillis());
        String token = ts + "." + sign(tool, payload, tenantId, operator, ts);
        remember(tool, payload, tenantId, operator, token);
        return token;
    }

    public void verify(String token, String tool, String payload, String tenantId, String operator) {
        if (token == null || token.isBlank()) {
            token = recall(tool, payload, tenantId, operator);
            log.info("预览令牌未随请求传入，按入参召回：tool={} payload={} 命中={}", tool, payload, token != null);
            if (token == null) {
                throw new BizException(400, "缺少确认令牌 previewToken：若用户尚未确认，请以 confirm=false 预览；"
                        + "若用户已确认，请先以 confirm=false 预览、再于同一轮以 confirm=true 提交（入参保持一致）");
            }
        }
        int idx = token.indexOf('.');
        if (idx <= 0) {
            throw new BizException(400, "确认令牌格式不正确");
        }
        String ts = token.substring(0, idx);
        String given = token.substring(idx + 1);
        long issuedAt;
        try {
            issuedAt = Long.parseLong(ts);
        } catch (NumberFormatException e) {
            throw new BizException(400, "确认令牌格式不正确");
        }
        if (System.currentTimeMillis() - issuedAt > TTL_MILLIS) {
            forget(tool, payload, tenantId, operator);
            throw new BizException(409, "确认令牌已过期，请重新获取预览");
        }
        String expected = sign(tool, payload, tenantId, operator, ts);
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(400, "确认令牌与本次操作内容不匹配，请重新预览");
        }
        // 一次性使用：校验通过即失效，避免重复提交同一预览
        forget(tool, payload, tenantId, operator);
    }

    // ---------------- 预览令牌旁路缓存 ----------------

    private void remember(String tool, String payload, String tenantId, String operator, String token) {
        String k = cacheKey(tool, payload, tenantId, operator);
        localPreview.put(k, System.currentTimeMillis());
        if (redis != null) {
            try {
                redis.opsForValue().set(k, token, TTL_MILLIS, TimeUnit.MILLISECONDS);
            } catch (RuntimeException ignore) {
                // Redis 不可用时退化为单机缓存
            }
        }
    }

    private String recall(String tool, String payload, String tenantId, String operator) {
        String k = cacheKey(tool, payload, tenantId, operator);
        if (redis != null) {
            try {
                String token = redis.opsForValue().get(k);
                if (token != null && !token.isBlank()) {
                    return token;
                }
            } catch (RuntimeException ignore) {
                // 退化到本地缓存
            }
        }
        Long issuedAt = localPreview.get(k);
        if (issuedAt == null) {
            return null;
        }
        if (System.currentTimeMillis() - issuedAt > TTL_MILLIS) {
            localPreview.remove(k);
            return null;
        }
        return null; // 本地只记时效，令牌本体在 Redis；无 Redis 时无法回收，按缺失处理
    }

    private void forget(String tool, String payload, String tenantId, String operator) {
        String k = cacheKey(tool, payload, tenantId, operator);
        localPreview.remove(k);
        if (redis != null) {
            try {
                redis.delete(k);
            } catch (RuntimeException ignore) {
                // ignore
            }
        }
    }

    private String cacheKey(String tool, String payload, String tenantId, String operator) {
        return KEY_PREFIX + tool + ":" + tenantId + ":" + operator + ":" + sha256(payload);
    }

    private String sha256(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(md.digest((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return Integer.toHexString(String.valueOf(raw).hashCode());
        }
    }

    private String sign(String tool, String payload, String tenantId, String operator, String ts) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            String raw = tool + "\n" + payload + "\n" + tenantId + "\n" + operator + "\n" + ts;
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new BizException(500, "确认令牌生成失败：" + e.getMessage());
        }
    }
}
