package com.example.aikb.agent;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.BizException;
import com.example.aikb.common.RequestId;
import com.example.aikb.common.SseSender;
import com.example.aikb.config.AiProperties;
import com.example.aikb.infra.ModelCircuitBreaker;
import com.example.aikb.model.dto.AgentChatRequest;
import com.example.aikb.model.dto.AgentChatResponse;
import com.example.aikb.service.AppConfigService;
import com.example.aikb.service.LlmUsageService;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.Result;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AgentService {

    private static final String DEGRADED_ANSWER = "服务暂时繁忙，已为您降级处理，请稍后再试。";

    private final KbAgent kbAgent;
    private final AiProperties aiProperties;
    private final ToolCallRecorder toolCallRecorder;
    private final ModelCircuitBreaker circuitBreaker;
    private final LlmUsageService llmUsageService;
    private final AppConfigService appConfigService;

    public AgentChatResponse chat(AgentChatRequest request) {
        if (aiProperties.getApiKey() == null || aiProperties.getApiKey().isBlank()) {
            throw new BizException(400, "未配置 ai.api-key，无法使用 Agent 能力");
        }
        String requestId = RequestId.current();
        String sessionId = request.sessionId() == null || request.sessionId().isBlank()
                ? UUID.randomUUID().toString()
                : request.sessionId();
        String userId = AuthContext.require().username();
        String tenantId = AuthContext.require().tenantId();
        AppConfigService.EffectiveConfig config = appConfigService.resolve(request.appId(), tenantId);

        llmUsageService.checkQuota(userId);
        if (!circuitBreaker.allowRequest()) {
            log.warn("熔断打开，Agent 直接降级。requestId={}", requestId);
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent", 0, 0, false, 0);
            return new AgentChatResponse(requestId, sessionId, DEGRADED_ANSWER, true, List.of(), 0);
        }

        AgentContext context = new AgentContext(requestId, sessionId, userId, tenantId,
                request.appId(), config);
        AgentContextHolder.set(context);
        ToolInvocationGuard.reset();
        toolCallRecorder.clear();

        long start = System.currentTimeMillis();
        try {
            // 会话记忆按租户 + 用户 + 会话隔离，避免不同用户历史串扰
            String memoryId = tenantId + ":" + userId + ":" + sessionId;
            Result<String> result = kbAgent.chat(memoryId, request.message().trim());
            circuitBreaker.onSuccess();

            TokenUsage usage = result.tokenUsage();
            int promptTokens = usage == null || usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
            int completionTokens = usage == null || usage.outputTokenCount() == null ? 0 : usage.outputTokenCount();
            long elapsed = System.currentTimeMillis() - start;
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent",
                    promptTokens, completionTokens, true, elapsed);
            return new AgentChatResponse(requestId, sessionId, result.content(), false,
                    toolCallRecorder.drain(), elapsed);
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            circuitBreaker.onFailure();
            log.error("Agent 调用失败，降级返回。requestId={}，session={}", requestId, sessionId, e);
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent", 0, 0, false,
                    System.currentTimeMillis() - start);
            return new AgentChatResponse(requestId, sessionId, DEGRADED_ANSWER, true, List.of(),
                    System.currentTimeMillis() - start);
        } finally {
            AgentContextHolder.clear();
            ToolInvocationGuard.reset();
            toolCallRecorder.clear();
        }
    }

    /**
     * SSE 流式 Agent 对话。
     * 工具调用阶段需要完整结果，因此先完成编排，再把最终回答分段推送，前端获得打字机效果。
     */
    public void streamChat(AgentChatRequest request, SseEmitter emitter) {
        String requestId = RequestId.current();
        String sessionId = request.sessionId() == null || request.sessionId().isBlank()
                ? UUID.randomUUID().toString()
                : request.sessionId();
        String userId = AuthContext.require().username();
        String tenantId = AuthContext.require().tenantId();
        AppConfigService.EffectiveConfig config;
        try {
            config = appConfigService.resolve(request.appId(), tenantId);
        } catch (BizException e) {
            SseSender.send(emitter, "error", Map.of("message", e.getMessage()));
            SseSender.complete(emitter);
            return;
        }

        if (aiProperties.getApiKey() == null || aiProperties.getApiKey().isBlank()) {
            SseSender.send(emitter, "error", Map.of("message", "未配置 ai.api-key，无法使用 Agent 能力"));
            SseSender.complete(emitter);
            return;
        }
        try {
            llmUsageService.checkQuota(userId);
        } catch (BizException e) {
            SseSender.send(emitter, "error", Map.of("message", e.getMessage()));
            SseSender.complete(emitter);
            return;
        }
        if (!circuitBreaker.allowRequest()) {
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent", 0, 0, false, 0);
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("requestId", requestId);
            meta.put("sessionId", sessionId);
            meta.put("toolCalls", List.of());
            SseSender.send(emitter, "meta", meta);
            SseSender.send(emitter, "delta", Map.of("text", DEGRADED_ANSWER));
            SseSender.send(emitter, "done", donePayload(requestId, 0, 0, 0, true));
            SseSender.complete(emitter);
            return;
        }

        AgentContext context = new AgentContext(requestId, sessionId, userId, tenantId,
                request.appId(), config);
        AgentContextHolder.set(context);
        ToolInvocationGuard.reset();
        toolCallRecorder.clear();

        long start = System.currentTimeMillis();
        try {
            String memoryId = tenantId + ":" + userId + ":" + sessionId;
            Result<String> result = kbAgent.chat(memoryId, request.message().trim());
            circuitBreaker.onSuccess();

            TokenUsage usage = result.tokenUsage();
            int promptTokens = usage == null || usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
            int completionTokens = usage == null || usage.outputTokenCount() == null ? 0 : usage.outputTokenCount();
            List<AgentChatResponse.ToolCallView> calls = toolCallRecorder.drain();

            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("requestId", requestId);
            meta.put("sessionId", sessionId);
            meta.put("toolCalls", calls);
            SseSender.send(emitter, "meta", meta);

            pushText(emitter, result.content());
            long elapsed = System.currentTimeMillis() - start;
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent",
                    promptTokens, completionTokens, true, elapsed);
            SseSender.send(emitter, "done",
                    donePayload(requestId, promptTokens, completionTokens, elapsed, false));
        } catch (Exception e) {
            circuitBreaker.onFailure();
            log.error("Agent 流式调用失败。requestId={}，session={}", requestId, sessionId, e);
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent", 0, 0, false,
                    System.currentTimeMillis() - start);
            SseSender.send(emitter, "error", Map.of("message", "Agent 调用失败，请稍后重试"));
        } finally {
            AgentContextHolder.clear();
            ToolInvocationGuard.reset();
            toolCallRecorder.clear();
            SseSender.complete(emitter);
        }
    }

    private void pushText(SseEmitter emitter, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        int pieceSize = 12;
        for (int index = 0; index < text.length(); index += pieceSize) {
            String piece = text.substring(index, Math.min(index + pieceSize, text.length()));
            if (!SseSender.send(emitter, "delta", Map.of("text", piece))) {
                return;
            }
            try {
                Thread.sleep(25L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private Map<String, Object> donePayload(String requestId, int promptTokens, int completionTokens,
                                            long elapsedMs, boolean degraded) {
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("requestId", requestId);
        done.put("promptTokens", promptTokens);
        done.put("completionTokens", completionTokens);
        done.put("elapsedMs", elapsedMs);
        done.put("degraded", degraded);
        return done;
    }
}
