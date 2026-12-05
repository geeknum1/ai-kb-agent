package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.config.AiProperties;
import com.example.aikb.mapper.KbAppMapper;
import com.example.aikb.mapper.LlmCallLogMapper;
import com.example.aikb.model.entity.KbApp;
import com.example.aikb.model.entity.LlmCallLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Token 统计与日限额。额度计数委托给 UsageCounter（单机内存 / Redis 可切换），调用日志仍落 MySQL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmUsageService {

    private static final String APP_USER_PREFIX = "app-";

    private final LlmCallLogMapper llmCallLogMapper;
    private final AiProperties aiProperties;
    private final UsageCounter usageCounter;
    private final KbAppMapper kbAppMapper;

    public void checkQuota(String userId) {
        if (!aiProperties.getQuota().isEnabled()) {
            return;
        }
        int[] limits = resolveLimits(userId);
        usageCounter.checkAndIncrement(userId, limits[0], limits[1]);
    }

    /**
     * 应用调用（伪用户 app-{id}）优先使用应用级日配额，未配置时回落到全局配额。
     */
    private int[] resolveLimits(String userId) {
        int requestLimit = aiProperties.getQuota().getDailyRequestLimit();
        int tokenLimit = aiProperties.getQuota().getDailyTokenLimit();
        if (userId != null && userId.startsWith(APP_USER_PREFIX)) {
            try {
                Long appId = Long.valueOf(userId.substring(APP_USER_PREFIX.length()));
                KbApp app = kbAppMapper.selectById(appId);
                if (app != null) {
                    if (app.getDailyRequestLimit() != null && app.getDailyRequestLimit() > 0) {
                        requestLimit = app.getDailyRequestLimit();
                    }
                    if (app.getDailyTokenLimit() != null && app.getDailyTokenLimit() > 0) {
                        tokenLimit = app.getDailyTokenLimit();
                    }
                }
            } catch (NumberFormatException ignored) {
                // 非应用伪用户，沿用全局配额
            }
        }
        return new int[]{requestLimit, tokenLimit};
    }

    public void record(String requestId, String sessionId, String userId, String tenantId, String scene,
                       int promptTokens, int completionTokens, boolean success, long elapsedMs) {
        int total = Math.max(0, promptTokens) + Math.max(0, completionTokens);
        BigDecimal cost = estimateCost(promptTokens, completionTokens);

        LlmCallLog entity = new LlmCallLog();
        entity.setRequestId(requestId);
        entity.setSessionId(sessionId);
        entity.setUserId(userId);
        entity.setTenantId(tenantId);
        entity.setScene(scene);
        entity.setModel(aiProperties.getChatModel());
        entity.setPromptTokens(promptTokens);
        entity.setCompletionTokens(completionTokens);
        entity.setTotalTokens(total);
        entity.setCost(cost);
        entity.setSuccess(success);
        entity.setElapsedMs((int) elapsedMs);
        entity.setCreateTime(LocalDateTime.now());
        try {
            llmCallLogMapper.insert(entity);
        } catch (Exception e) {
            log.warn("模型调用日志写入失败：{}", e.getMessage());
        }

        usageCounter.addTokens(userId, total);
    }

    public UsageSnapshot snapshot(String userId) {
        UsageCounter.Slot slot = usageCounter.snapshot(userId);
        int[] limits = resolveLimits(userId);
        return new UsageSnapshot(userId, slot.requests(), slot.tokens(), limits[0], limits[1]);
    }

    public TodayStats todayStats() {
        LocalDateTime start = LocalDate.now().atStartOfDay();
        List<LlmCallLog> logs = llmCallLogMapper.selectList(new LambdaQueryWrapper<LlmCallLog>()
                .ge(LlmCallLog::getCreateTime, start));
        long calls = logs.size();
        long promptTokens = 0;
        long completionTokens = 0;
        BigDecimal cost = BigDecimal.ZERO;
        Map<String, Long> callsByScene = new LinkedHashMap<>();
        Map<String, Long> tokensByUser = new LinkedHashMap<>();
        for (LlmCallLog log : logs) {
            promptTokens += nullSafe(log.getPromptTokens());
            completionTokens += nullSafe(log.getCompletionTokens());
            cost = cost.add(log.getCost() == null ? BigDecimal.ZERO : log.getCost());
            callsByScene.merge(log.getScene() == null ? "unknown" : log.getScene(), 1L, Long::sum);
            tokensByUser.merge(log.getUserId() == null ? "anonymous" : log.getUserId(),
                    (long) nullSafe(log.getTotalTokens()), Long::sum);
        }
        return new TodayStats(calls, promptTokens, completionTokens,
                promptTokens + completionTokens, cost.setScale(6, RoundingMode.HALF_UP),
                callsByScene, tokensByUser);
    }

    private BigDecimal estimateCost(int promptTokens, int completionTokens) {
        BigDecimal prompt = BigDecimal.valueOf(Math.max(0, promptTokens))
                .multiply(BigDecimal.valueOf(aiProperties.getCost().getPromptPer1k()))
                .divide(BigDecimal.valueOf(1000), 8, RoundingMode.HALF_UP);
        BigDecimal completion = BigDecimal.valueOf(Math.max(0, completionTokens))
                .multiply(BigDecimal.valueOf(aiProperties.getCost().getCompletionPer1k()))
                .divide(BigDecimal.valueOf(1000), 8, RoundingMode.HALF_UP);
        return prompt.add(completion).setScale(6, RoundingMode.HALF_UP);
    }

    private static long nullSafe(Integer value) {
        return value == null ? 0L : value;
    }

    public record UsageSnapshot(String userId, long requests, long tokens,
                                int requestLimit, int tokenLimit) {
    }

    public record TodayStats(long calls, long promptTokens, long completionTokens, long totalTokens,
                             BigDecimal cost, Map<String, Long> callsByScene,
                             Map<String, Long> tokensByUser) {
    }
}
