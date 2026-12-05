package com.example.aikb.agent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 单次请求内的工具调用次数上限，防止模型在工具之间反复横跳。
 * 计数按 memoryId 维护，流式/并行工具调用不会因为线程切换而重置或串号。
 */
public final class ToolInvocationGuard {

    private static final int MAX_INVOCATIONS = 12;
    private static final Map<String, AtomicInteger> COUNTERS = new ConcurrentHashMap<>();

    private ToolInvocationGuard() {
    }

    public static boolean tryAcquire(String memoryId) {
        AtomicInteger counter = COUNTERS.computeIfAbsent(memoryId == null ? "" : memoryId,
                ignored -> new AtomicInteger());
        return counter.incrementAndGet() <= MAX_INVOCATIONS;
    }

    public static void reset(String memoryId) {
        if (memoryId == null) {
            COUNTERS.clear();
            return;
        }
        COUNTERS.remove(memoryId);
    }
}
