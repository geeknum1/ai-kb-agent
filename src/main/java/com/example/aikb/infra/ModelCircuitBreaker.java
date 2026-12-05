package com.example.aikb.infra;

import com.example.aikb.config.AiProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 轻量熔断器：连续失败达到阈值后打开，一段时间内直接走降级；
 * 到期后放行一个探测请求，成功则恢复，失败则继续熔断。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModelCircuitBreaker {

    private final AiProperties aiProperties;
    private final AtomicInteger consecutiveFailures = new AtomicInteger();
    private final AtomicBoolean halfOpenProbe = new AtomicBoolean(false);
    private volatile boolean open = false;
    private volatile long openUntil = 0L;

    public boolean allowRequest() {
        if (!open) {
            return true;
        }
        if (System.currentTimeMillis() < openUntil) {
            return false;
        }
        return halfOpenProbe.compareAndSet(false, true);
    }

    public void onSuccess() {
        if (open) {
            log.info("模型调用恢复，熔断器关闭");
        }
        open = false;
        halfOpenProbe.set(false);
        consecutiveFailures.set(0);
    }

    public void onFailure() {
        if (open) {
            reopen();
            return;
        }
        if (consecutiveFailures.incrementAndGet() >= aiProperties.getProtection().getFailureThreshold()) {
            reopen();
        }
    }

    public boolean isOpen() {
        return open && System.currentTimeMillis() < openUntil;
    }

    private void reopen() {
        open = true;
        halfOpenProbe.set(false);
        consecutiveFailures.set(0);
        openUntil = System.currentTimeMillis() + aiProperties.getProtection().getOpenSeconds() * 1000L;
        log.warn("模型调用熔断打开，{} 秒内直接降级", aiProperties.getProtection().getOpenSeconds());
    }
}
