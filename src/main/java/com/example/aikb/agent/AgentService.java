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
import dev.langchain4j.service.TokenStream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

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
        String memoryId = context.memoryKey();
        AgentContextHolder.set(context);
        ToolInvocationGuard.reset(memoryId);
        toolCallRecorder.open(memoryId);

        long start = System.currentTimeMillis();
        try {
            Result<String> result = kbAgent.chat(memoryId, request.message().trim());
            circuitBreaker.onSuccess();

            TokenUsage usage = result.tokenUsage();
            int promptTokens = usage == null || usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
            int completionTokens = usage == null || usage.outputTokenCount() == null ? 0 : usage.outputTokenCount();
            long elapsed = System.currentTimeMillis() - start;
            llmUsageService.record(requestId, sessionId, userId, tenantId, "agent",
                    promptTokens, completionTokens, true, elapsed);
            return new AgentChatResponse(requestId, sessionId, result.content(), false,
                    toolCallRecorder.drain(memoryId), elapsed);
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
            ToolInvocationGuard.reset(memoryId);
            toolCallRecorder.clear(memoryId);
        }
    }

    /**
     * SSE 流式 Agent 对话：真流式。
     * <p>
     * 先下发 meta（前端据此建消息壳），工具调用阶段静默执行，最终回答由模型按 token 回调，
     * 拿到 token 立即写回 SSE；工具调用明细在 done 事件里一并返回，避免为了展示工具而等整段回答生成完。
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
            SseSender.send(emitter, "done", donePayload(requestId, 0, 0, 0, true, List.of()));
            SseSender.complete(emitter);
            return;
        }

        AgentContext context = new AgentContext(requestId, sessionId, userId, tenantId,
                request.appId(), config);
        String memoryId = context.memoryKey();
        AgentContextHolder.set(context);
        ToolInvocationGuard.reset(memoryId);
        toolCallRecorder.open(memoryId);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("requestId", requestId);
        meta.put("sessionId", sessionId);
        meta.put("toolCalls", List.of());
        SseSender.send(emitter, "meta", meta);

        long start = System.currentTimeMillis();
        CountDownLatch finished = new CountDownLatch(1);
        AtomicBoolean failed = new AtomicBoolean(false);
        AtomicReference<String> failure = new AtomicReference<>("");
        AtomicReference<TokenUsage> usageRef = new AtomicReference<>();
        StringBuilder answer = new StringBuilder();

        try {
            TokenStream stream = kbAgent.chatStream(memoryId, request.message().trim());
            stream.onPartialResponse(token -> {
                        answer.append(token);
                        SseSender.send(emitter, "delta", Map.of("text", token));
                    })
                    .onCompleteResponse(response -> {
                        usageRef.set(response.tokenUsage());
                        finished.countDown();
                    })
                    .onError(error -> {
                        failure.set(error == null ? "unknown" : String.valueOf(error.getMessage()));
                        failed.set(true);
                        finished.countDown();
                    })
                    .start();

            long waitSeconds = Math.max(60L, Math.min(300L, aiProperties.getTimeoutSeconds() * 4L));
            if (!finished.await(waitSeconds, TimeUnit.SECONDS)) {
                failed.set(true);
                failure.set("响应超时，请稍后重试");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failed.set(true);
            failure.set("请求被中断");
        } catch (Exception e) {
            failed.set(true);
            failure.set(e.getMessage());
        }

        long elapsed = System.currentTimeMillis() - start;
        try {
            if (failed.get()) {
                circuitBreaker.onFailure();
                log.error("Agent 流式调用失败。requestId={}，session={}，原因：{}",
                        requestId, sessionId, failure.get());
                llmUsageService.record(requestId, sessionId, userId, tenantId, "agent", 0, 0, false, elapsed);
                if (answer.length() == 0) {
                    SseSender.send(emitter, "error", Map.of("message",
                            failure.get() == null || failure.get().isBlank()
                                    ? "Agent 调用失败，请稍后重试" : failure.get()));
                }
                SseSender.send(emitter, "done", donePayload(requestId, 0, 0, elapsed, true,
                        toolCallRecorder.drain(memoryId)));
            } else {
                circuitBreaker.onSuccess();
                TokenUsage usage = usageRef.get();
                int promptTokens = usage == null || usage.inputTokenCount() == null ? 0 : usage.inputTokenCount();
                int completionTokens = usage == null || usage.outputTokenCount() == null ? 0 : usage.outputTokenCount();
                llmUsageService.record(requestId, sessionId, userId, tenantId, "agent",
                        promptTokens, completionTokens, true, elapsed);
                SseSender.send(emitter, "done", donePayload(requestId, promptTokens, completionTokens,
                        elapsed, false, toolCallRecorder.drain(memoryId)));
            }
        } finally {
            AgentContextHolder.clear();
            ToolInvocationGuard.reset(memoryId);
            toolCallRecorder.clear(memoryId);
            SseSender.complete(emitter);
        }
    }

    private Map<String, Object> donePayload(String requestId, int promptTokens, int completionTokens,
                                            long elapsedMs, boolean degraded,
                                            List<AgentChatResponse.ToolCallView> toolCalls) {
        Map<String, Object> done = new LinkedHashMap<>();
        done.put("requestId", requestId);
        done.put("promptTokens", promptTokens);
        done.put("completionTokens", completionTokens);
        done.put("elapsedMs", elapsedMs);
        done.put("degraded", degraded);
        done.put("toolCalls", toolCalls);
        return done;
    }
}
