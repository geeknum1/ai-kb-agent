package com.example.aikb.agent;

import com.example.aikb.service.AppConfigService;

public record AgentContext(String requestId, String sessionId, String userId, String tenantId,
                           Long appId, AppConfigService.EffectiveConfig config) {

    /** 与 LangChain4j 的 memoryId 保持一致：租户 + 用户 + 会话。 */
    public String memoryKey() {
        return tenantId + ":" + userId + ":" + sessionId;
    }
}
