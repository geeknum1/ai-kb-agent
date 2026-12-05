package com.example.aikb.service;

import com.example.aikb.common.BizException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内额度计数（单机默认）。重启后计数清零，多实例之间不共享。
 */
@Component
@ConditionalOnProperty(name = "app.state.store", havingValue = "memory", matchIfMissing = true)
public class InMemoryUsageCounter implements UsageCounter {

    private final Map<String, DailyUsage> dailyUsage = new ConcurrentHashMap<>();

    @Override
    public void checkAndIncrement(String userId, int requestLimit, int tokenLimit) {
        DailyUsage usage = currentUsage(userId);
        synchronized (usage) {
            if (usage.requests >= requestLimit) {
                throw new BizException(429, "今日调用次数已达上限，请明天再试或联系管理员");
            }
            if (usage.tokens >= tokenLimit) {
                throw new BizException(429, "今日 Token 额度已用尽，请明天再试或联系管理员");
            }
            usage.requests++;
        }
    }

    @Override
    public void addTokens(String userId, long tokens) {
        if (tokens <= 0) {
            return;
        }
        DailyUsage usage = currentUsage(userId);
        synchronized (usage) {
            usage.tokens += tokens;
        }
    }

    @Override
    public Slot snapshot(String userId) {
        DailyUsage usage = currentUsage(userId);
        synchronized (usage) {
            return new Slot(usage.requests, usage.tokens);
        }
    }

    private DailyUsage currentUsage(String userId) {
        String key = LocalDate.now().format(DateTimeFormatter.ISO_DATE) + ":" + normalize(userId);
        return dailyUsage.computeIfAbsent(key, keyValue -> new DailyUsage());
    }

    private static String normalize(String userId) {
        return userId == null || userId.isBlank() ? "anonymous" : userId;
    }

    private static final class DailyUsage {
        private int requests;
        private long tokens;
    }
}
