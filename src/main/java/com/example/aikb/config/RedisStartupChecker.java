package com.example.aikb.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis 启动自检：state.store=redis 时，启动阶段必须能连通 Redis，否则直接启动失败。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.state.store", havingValue = "redis")
public class RedisStartupChecker implements InitializingBean {

    private final StringRedisTemplate redis;

    @Override
    public void afterPropertiesSet() {
        try {
            String pong = redis.execute((RedisCallback<String>) RedisConnection::ping);
            if (!"PONG".equalsIgnoreCase(pong)) {
                throw new IllegalStateException("PING 返回异常：" + pong);
            }
            log.info("Redis 启动自检通过：state.store=redis");
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Redis 启动自检失败，请检查 spring.data.redis.* 配置及 Redis 服务：" + e.getMessage(), e);
        }
    }
}
