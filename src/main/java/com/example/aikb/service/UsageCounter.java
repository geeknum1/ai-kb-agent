package com.example.aikb.service;

/**
 * 日额度计数：记录每个作用域（租户:用户）当天的请求次数与 Token 消耗。
 * 进程内实现仅适用于单机；多实例部署使用 Redis 实现。
 */
public interface UsageCounter {

    /** 校验并占用一次请求额度，超限抛出 429。scope 形如 tenantId:username。 */
    void checkAndIncrement(String scope, int requestLimit, int tokenLimit);

    /** 记录模型消耗的 Token。 */
    void addTokens(String scope, long tokens);

    /** 查询当日使用量。 */
    Slot snapshot(String scope);

    record Slot(long requests, long tokens) {
    }
}
