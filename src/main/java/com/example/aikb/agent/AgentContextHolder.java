package com.example.aikb.agent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具执行期间的用户上下文。
 * <p>
 * 除了保留 ThreadLocal 方便同步调用，还按 memoryId 注册一份：流式响应、并行工具调用时
 * 回调线程与请求线程不一定是同一个，只靠 ThreadLocal 会丢上下文，工具就会误报「缺少用户上下文」。
 */
public final class AgentContextHolder {

    private static final ThreadLocal<AgentContext> HOLDER = new ThreadLocal<>();
    private static final Map<String, AgentContext> BY_MEMORY_ID = new ConcurrentHashMap<>();

    private AgentContextHolder() {
    }

    public static void set(AgentContext context) {
        if (context == null) {
            return;
        }
        HOLDER.set(context);
        BY_MEMORY_ID.put(context.memoryKey(), context);
    }

    public static AgentContext get() {
        return HOLDER.get();
    }

    /**
     * 按 memoryId 取上下文；当前线程已有同一请求的上下文时直接复用，避免跨线程读不到。
     */
    public static AgentContext get(String memoryId) {
        AgentContext current = HOLDER.get();
        if (current != null && (memoryId == null || memoryId.equals(current.memoryKey()))) {
            return current;
        }
        return memoryId == null ? null : BY_MEMORY_ID.get(memoryId);
    }

    public static void clear() {
        AgentContext current = HOLDER.get();
        if (current != null) {
            BY_MEMORY_ID.remove(current.memoryKey());
        }
        HOLDER.remove();
    }

    public static void clear(String memoryId) {
        if (memoryId != null) {
            BY_MEMORY_ID.remove(memoryId);
        }
    }
}
