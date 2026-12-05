package com.example.aikb.service;

import com.example.aikb.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

/**
 * Redis 额度计数：多实例共享，按天分键并自动过期。
 * 校验与自增通过 Lua 原子完成，避免并发下超发。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.state.store", havingValue = "redis")
public class RedisUsageCounter implements UsageCounter {

    private static final String KEY_PREFIX = "ai:quota:";
    private static final long TTL_SECONDS = 2 * 24 * 3600L;

    private static final DefaultRedisScript<Long> CHECK_SCRIPT = new DefaultRedisScript<>("""
            local requests = tonumber(redis.call('HGET', KEYS[1], 'requests') or '0')
            local tokens = tonumber(redis.call('HGET', KEYS[1], 'tokens') or '0')
            if requests >= tonumber(ARGV[1]) then return 1 end
            if tokens >= tonumber(ARGV[2]) then return 2 end
            redis.call('HINCRBY', KEYS[1], 'requests', 1)
            redis.call('EXPIRE', KEYS[1], ARGV[3])
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;

    @Override
    public void checkAndIncrement(String userId, int requestLimit, int tokenLimit) {
        Long result = redis.execute(CHECK_SCRIPT, List.of(key(userId)),
                String.valueOf(requestLimit), String.valueOf(tokenLimit), String.valueOf(TTL_SECONDS));
        if (result == null || result == 0L) {
            return;
        }
        if (result == 1L) {
            throw new BizException(429, "今日调用次数已达上限，请明天再试或联系管理员");
        }
        throw new BizException(429, "今日 Token 额度已用尽，请明天再试或联系管理员");
    }

    @Override
    public void addTokens(String userId, long tokens) {
        if (tokens <= 0) {
            return;
        }
        String key = key(userId);
        redis.opsForHash().increment(key, "tokens", tokens);
        redis.expire(key, Duration.ofSeconds(TTL_SECONDS));
    }

    @Override
    public Slot snapshot(String userId) {
        String key = key(userId);
        Object requests = redis.opsForHash().get(key, "requests");
        Object tokens = redis.opsForHash().get(key, "tokens");
        return new Slot(parse(requests), parse(tokens));
    }

    private static long parse(Object value) {
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static String key(String userId) {
        String normalized = userId == null || userId.isBlank() ? "anonymous" : userId;
        return KEY_PREFIX + LocalDate.now() + ":" + normalized;
    }
}
