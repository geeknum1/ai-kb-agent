package com.example.aikb.agent;

import com.example.aikb.service.AppConfigService;

public record AgentContext(String requestId, String sessionId, String userId, String tenantId,
                           Long appId, AppConfigService.EffectiveConfig config) {
}
