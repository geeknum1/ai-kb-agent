package com.example.aikb.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.mapper.KbAppMapper;
import com.example.aikb.model.dto.AskRequest;
import com.example.aikb.model.dto.AskResponse;
import com.example.aikb.model.dto.OpenChatRequest;
import com.example.aikb.model.dto.OpenChatResponse;
import com.example.aikb.model.entity.KbApp;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.AiQuotaService;
import com.example.aikb.service.OpenApiRateLimiter;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 对外开放接口：使用应用 API Key 鉴权，按应用限流，不依赖 JWT。
 * Key 支持 X-API-Key 或 Authorization: Bearer &lt;key&gt;。
 *
 * <p>业务侧只做 API Key 校验、限流与审计，检索与生成委托给独立 AI 服务；
 * 应用级调用没有"人"的身份，dept 传 null，仅能看到未受部门限制的文档。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/open/v1")
@RequiredArgsConstructor
public class OpenApiController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final KbAppMapper kbAppMapper;
    private final AiClient aiClient;
    private final OpenApiRateLimiter rateLimiter;
    private final AuditService auditService;
    private final AiQuotaService quotaService;

    @PostMapping("/chat")
    public ResponseEntity<Result<OpenChatResponse>> chat(
            @RequestHeader(value = "X-API-Key", required = false) String apiKeyHeader,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            @Valid @RequestBody OpenChatRequest request) {
        String apiKey = extractKey(apiKeyHeader, authorization);
        if (apiKey == null) {
            return ResponseEntity.status(401).body(Result.fail(401, "缺少 API Key"));
        }
        KbApp app = kbAppMapper.selectOne(new LambdaQueryWrapper<KbApp>()
                .eq(KbApp::getApiKey, apiKey)
                .eq(KbApp::getStatus, true)
                .last("LIMIT 1"));
        if (app == null) {
            return ResponseEntity.status(401).body(Result.fail(401, "无效的 API Key"));
        }
        try {
            rateLimiter.check(app.getId());
        } catch (BizException e) {
            return ResponseEntity.status(429).body(Result.fail(e.getCode(), e.getMessage()));
        }

        AuthContext.set(new AuthUser(0L, "app-" + app.getId(), app.getName(), app.getTenantId(), "USER", null));
        try {
            quotaService.enter(AuthContext.require(), "open_api");
            AskResponse response = aiClient.ask(new AskRequest(request.sessionId(),
                    request.question(), request.topK(), app.getId()));
            auditService.record(AuditService.OPEN_API_CHAT, "app:" + app.getId(),
                    "refused=" + response.refused() + ", degraded=" + response.degraded(), true);
            return ResponseEntity.ok(Result.ok(OpenChatResponse.from(response)));
        } catch (BizException e) {
            auditService.record(AuditService.OPEN_API_CHAT, "app:" + app.getId(),
                    "error=" + e.getMessage(), false);
            int status = e.getCode() >= 400 && e.getCode() < 600 ? e.getCode() : 400;
            return ResponseEntity.status(status).body(Result.fail(e.getCode(), e.getMessage()));
        } finally {
            AuthContext.clear();
        }
    }

    private static String extractKey(String apiKeyHeader, String authorization) {
        if (apiKeyHeader != null && !apiKeyHeader.isBlank()) {
            return apiKeyHeader.trim();
        }
        if (authorization != null && authorization.startsWith(BEARER_PREFIX)) {
            String token = authorization.substring(BEARER_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }
}