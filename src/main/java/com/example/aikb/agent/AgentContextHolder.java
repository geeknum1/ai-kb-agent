package com.example.aikb.agent;

/**
 * 工具执行期间的用户上下文。由 AgentService 在调用模型前写入，调用结束后清理。
 * 工具方法不通过模型参数接收 userId/tenantId，避免被模型伪造。
 */
public final class AgentContextHolder {

    private static final ThreadLocal<AgentContext> HOLDER = new ThreadLocal<>();

    private AgentContextHolder() {
    }

    public static void set(AgentContext context) {
        HOLDER.set(context);
    }

    public static AgentContext get() {
        return HOLDER.get();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
