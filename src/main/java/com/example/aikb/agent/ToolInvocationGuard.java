package com.example.aikb.agent;

/**
 * 单次请求内的工具调用次数上限，防止模型在工具之间反复横跳。
 */
public final class ToolInvocationGuard {

    private static final int MAX_INVOCATIONS = 12;
    private static final ThreadLocal<int[]> COUNTER = ThreadLocal.withInitial(() -> new int[]{0});

    private ToolInvocationGuard() {
    }

    public static boolean tryAcquire() {
        int current = COUNTER.get()[0];
        if (current >= MAX_INVOCATIONS) {
            return false;
        }
        COUNTER.get()[0] = current + 1;
        return true;
    }

    public static void reset() {
        COUNTER.remove();
    }
}
