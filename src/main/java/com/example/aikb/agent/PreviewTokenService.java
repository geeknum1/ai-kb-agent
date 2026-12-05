package com.example.aikb.agent;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 写操作预览凭证：预览阶段签发，执行阶段一次性消费。
 * <p>
 * 目的是把「用户是否已确认执行」从提示词约束变成代码约束：
 * 模型必须先拿到预览（上一步真实算过的参数），才能带着凭证落库；凭证一次有效，避免重复建单。
 */
@Component
public class PreviewTokenService {

    private static final long TTL_MILLIS = 10 * 60 * 1000L;

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public String issue(String tool, String fingerprint) {
        evictExpired();
        String token = UUID.randomUUID().toString().replace("-", "");
        entries.put(token, new Entry(tool, fingerprint, System.currentTimeMillis() + TTL_MILLIS));
        return token;
    }

    /**
     * 校验并消费凭证：工具名、参数指纹必须与预览时一致，且未过期、未使用过。
     */
    public boolean consume(String token, String tool, String fingerprint) {
        if (token == null || token.isBlank()) {
            return false;
        }
        Entry entry = entries.get(token);
        if (entry == null) {
            return false;
        }
        if (entry.expiresAt < System.currentTimeMillis()) {
            entries.remove(token);
            return false;
        }
        if (!entry.tool.equals(tool) || !entry.fingerprint.equals(fingerprint)) {
            return false;
        }
        return entries.remove(token) != null;
    }

    private void evictExpired() {
        long now = System.currentTimeMillis();
        entries.entrySet().removeIf(item -> item.getValue().expiresAt < now);
    }

    private record Entry(String tool, String fingerprint, long expiresAt) {
    }
}
