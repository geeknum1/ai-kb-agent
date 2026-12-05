package com.example.aikb.infra;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 共享状态健康检查：memory 模式直接 UP，不探测 Redis；
 * redis 模式执行 PING，Redis 不可用时健康状态变为 DOWN。
 */
@Component
public class StateStoreHealthIndicator implements HealthIndicator {

    private final StringRedisTemplate redis;
    private final String stateStore;

    public StateStoreHealthIndicator(StringRedisTemplate redis,
                                     @Value("${app.state.store:memory}") String stateStore) {
        this.redis = redis;
        this.stateStore = stateStore;
    }

    @Override
    public Health health() {
        if (!"redis".equalsIgnoreCase(stateStore)) {
            return Health.up().withDetail("stateStore", "memory").build();
        }
        try {
            String pong = redis.execute((RedisCallback<String>) RedisConnection::ping);
            if ("PONG".equalsIgnoreCase(pong)) {
                return Health.up().withDetail("stateStore", "redis").build();
            }
            return Health.down()
                    .withDetail("stateStore", "redis")
                    .withDetail("ping", String.valueOf(pong))
                    .build();
        } catch (Exception e) {
            return Health.down(e).withDetail("stateStore", "redis").build();
        }
    }
}
