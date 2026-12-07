package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.example.aikb.mapper.AiQuotaPolicyMapper;
import com.example.aikb.model.entity.AiQuotaPolicy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AI 配额与用量的唯一真相来源（业务系统侧）。
 *
 * <p>拆分后模型调用发生在 AI 服务，但"谁能用多少"属于业务约束：租户、登录态、套餐都在业务库。
 * 因此配额判定（入口抢占）与 Token 记账（调用结束后回填）都放在这里，
 * 计数落在 {@link UsageCounter}（多实例为 Redis，按天自动过期）。</p>
 *
 * <p>策略优先级：ai_quota_policy 按租户配置 > application.yml 的 ai.quota 默认值。
 * 策略缓存 60 秒，管理员改完额度最多 1 分钟生效，避免每次问答都读库。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AiQuotaService {

    private static final String DEFAULT_TENANT = "default";
    private static final Duration POLICY_TTL = Duration.ofSeconds(60);

    private final UsageCounter usageCounter;
    private final AiQuotaPolicyMapper policyMapper;
    private final AiProperties aiProperties;

    private final Map<String, CachedPolicy> policyCache = new ConcurrentHashMap<>();

    /** 网关入口调用：占用一次请求额度，超限抛 429。 */
    public Decision enter(AuthUser user, String scene) {
        String tenantId = tenant(user);
        EffectiveQuota quota = quotaOf(tenantId);
        if (!quota.enabled()) {
            return new Decision(true, quota, 0, 0, "");
        }
        String scope = scope(tenantId, user == null ? null : user.username());
        try {
            usageCounter.checkAndIncrement(scope, quota.requestLimit(), quota.tokenLimit());
        } catch (BizException e) {
            UsageCounter.Slot slot = usageCounter.snapshot(scope);
            log.warn("配额拦截 tenant={} user={} scene={} requests={} tokens={} limit={}",
                    tenantId, user == null ? "-" : user.username(), scene,
                    slot.requests(), slot.tokens(), quota.requestLimit());
            throw e;
        }
        UsageCounter.Slot slot = usageCounter.snapshot(scope);
        return new Decision(true, quota, slot.requests(), slot.tokens(), "");
    }

    /** 供 AI 服务在每次模型调用前快速判断（只读，不占额度，不抛异常）。 */
    public Decision peek(String tenantId, String username, String scene) {
        String effectiveTenant = tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
        EffectiveQuota quota = quotaOf(effectiveTenant);
        if (!quota.enabled()) {
            return new Decision(true, quota, 0, 0, "disabled");
        }
        UsageCounter.Slot slot = usageCounter.snapshot(scope(effectiveTenant, username));
        // 当前这次请求已被网关入口计入，因此用 > 而不是 >=，否则双检会把额度砍掉一次
        if (slot.requests() > quota.requestLimit()) {
            return new Decision(false, quota, slot.requests(), slot.tokens(), "今日调用次数已达上限");
        }
        if (slot.tokens() >= quota.tokenLimit()) {
            return new Decision(false, quota, slot.requests(), slot.tokens(), "今日 Token 额度已用尽");
        }
        return new Decision(true, quota, slot.requests(), slot.tokens(), "");
    }

    /** AI 服务回调：回填本次模型调用实际消耗的 Token。 */
    public void report(String tenantId, String username, int promptTokens, int completionTokens) {
        long total = Math.max(0, promptTokens) + Math.max(0, completionTokens);
        if (total <= 0) {
            return;
        }
        String effectiveTenant = tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
        usageCounter.addTokens(scope(effectiveTenant, username), total);
    }

    public UsageView usageOf(String tenantId, String username) {
        String effectiveTenant = tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
        EffectiveQuota quota = quotaOf(effectiveTenant);
        UsageCounter.Slot slot = usageCounter.snapshot(scope(effectiveTenant, username));
        return new UsageView(effectiveTenant, username, slot.requests(), slot.tokens(),
                quota.requestLimit(), quota.tokenLimit(), quota.enabled());
    }

    public java.util.List<AiQuotaPolicy> listPolicies() {
        return policyMapper.selectList(new LambdaQueryWrapper<AiQuotaPolicy>()
                .orderByAsc(AiQuotaPolicy::getTenantId));
    }

    public AiQuotaPolicy savePolicy(String tenantId, Integer requestLimit, Integer tokenLimit, Boolean enabled) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new BizException(400, "tenantId 不能为空");
        }
        int request = requestLimit == null ? aiProperties.getQuota().getDailyRequestLimit() : requestLimit;
        int token = tokenLimit == null ? aiProperties.getQuota().getDailyTokenLimit() : tokenLimit;
        if (request <= 0 || token <= 0) {
            throw new BizException(400, "额度必须为正整数");
        }
        AiQuotaPolicy existing = policyMapper.selectOne(new LambdaQueryWrapper<AiQuotaPolicy>()
                .eq(AiQuotaPolicy::getTenantId, tenantId).last("LIMIT 1"));
        if (existing == null) {
            existing = new AiQuotaPolicy();
            existing.setTenantId(tenantId);
            existing.setDailyRequestLimit(request);
            existing.setDailyTokenLimit(token);
            existing.setEnabled(enabled == null || enabled ? 1 : 0);
            existing.setUpdateTime(LocalDateTime.now());
            policyMapper.insert(existing);
        } else {
            existing.setDailyRequestLimit(request);
            existing.setDailyTokenLimit(token);
            existing.setEnabled(enabled == null ? existing.getEnabled() : (enabled ? 1 : 0));
            existing.setUpdateTime(LocalDateTime.now());
            policyMapper.updateById(existing);
        }
        policyCache.remove(tenantId);
        log.info("配额策略更新 tenant={} requestLimit={} tokenLimit={} enabled={}",
                tenantId, request, token, existing.getEnabled());
        return existing;
    }

    private EffectiveQuota quotaOf(String tenantId) {
        CachedPolicy cached = policyCache.get(tenantId);
        if (cached != null && cached.expireAt().isAfter(LocalDateTime.now())) {
            return cached.quota();
        }
        EffectiveQuota quota = loadQuota(tenantId);
        policyCache.put(tenantId, new CachedPolicy(quota, LocalDateTime.now().plus(POLICY_TTL)));
        return quota;
    }

    private EffectiveQuota loadQuota(String tenantId) {
        boolean globalEnabled = aiProperties.getQuota().isEnabled();
        AiQuotaPolicy policy = null;
        try {
            policy = policyMapper.selectOne(new LambdaQueryWrapper<AiQuotaPolicy>()
                    .eq(AiQuotaPolicy::getTenantId, tenantId).last("LIMIT 1"));
        } catch (Exception e) {
            log.warn("读取配额策略失败，回落默认值：{}", e.getMessage());
        }
        if (policy == null) {
            return new EffectiveQuota(globalEnabled,
                    aiProperties.getQuota().getDailyRequestLimit(),
                    aiProperties.getQuota().getDailyTokenLimit());
        }
        boolean enabled = globalEnabled && (policy.getEnabled() == null || policy.getEnabled() == 1);
        return new EffectiveQuota(enabled,
                policy.getDailyRequestLimit() == null
                        ? aiProperties.getQuota().getDailyRequestLimit() : policy.getDailyRequestLimit(),
                policy.getDailyTokenLimit() == null
                        ? aiProperties.getQuota().getDailyTokenLimit() : policy.getDailyTokenLimit());
    }

    private static String tenant(AuthUser user) {
        if (user == null || user.tenantId() == null || user.tenantId().isBlank()) {
            return DEFAULT_TENANT;
        }
        return user.tenantId();
    }

    private static String scope(String tenantId, String username) {
        String user = username == null || username.isBlank() ? "anonymous" : username;
        return tenantId + ":" + user;
    }

    private record CachedPolicy(EffectiveQuota quota, LocalDateTime expireAt) {
    }

    public record EffectiveQuota(boolean enabled, int requestLimit, int tokenLimit) {
    }

    public record Decision(boolean allowed, EffectiveQuota quota, long requests, long tokens, String reason) {
    }

    public record UsageView(String tenantId, String username, long requests, long tokens,
                            int requestLimit, int tokenLimit, boolean enabled) {
    }
}
