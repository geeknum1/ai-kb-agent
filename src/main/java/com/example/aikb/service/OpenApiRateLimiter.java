package com.example.aikb.service;

import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对外开放接口的按应用分钟级限流。单实例内存实现，多实例部署时需替换为 Redis。
 */
@Component
@RequiredArgsConstructor
public class OpenApiRateLimiter {

    private static final long WINDOW_MILLIS = 60_000L;

    private final AiProperties aiProperties;
    private final Map<Long, Deque<Long>> windows = new ConcurrentHashMap<>();

    public void check(Long appId) {
        int limit = aiProperties.getOpenApi().getRateLimitPerMinute();
        if (limit <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        Deque<Long> window = windows.computeIfAbsent(appId, key -> new ArrayDeque<>());
        synchronized (window) {
            while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MILLIS) {
                window.pollFirst();
            }
            if (window.size() >= limit) {
                throw new BizException(429, "请求过于频繁，请稍后再试");
            }
            window.addLast(now);
        }
    }
}
