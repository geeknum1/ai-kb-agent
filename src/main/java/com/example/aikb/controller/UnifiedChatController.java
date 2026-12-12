package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.model.dto.UnifiedChatRequest;
import com.example.aikb.service.AiQuotaService;
import com.example.aikb.service.AuditService;
import com.example.aikb.service.ChatHistoryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 统一问答网关：鉴权、限流、配额仍在业务侧完成，意图分流与执行在独立 AI 服务。
 *
 * <p>会话历史也落在业务侧：同步接口直接取回答，流式接口旁路转发字节再解析，
 * 两条路径都写「用户问 + 助手答」，历史写入失败只记日志，不影响回答。</p>
 */
@Slf4j
@RestController
@RequestMapping("/api/chat/unified")
@RequiredArgsConstructor
public class UnifiedChatController {

    private final AiClient aiClient;
    private final AiQuotaService quotaService;
    private final com.example.aikb.service.AppConfigService appConfigService;
    private final ChatHistoryService chatHistoryService;
    private final com.example.aikb.service.AuditService auditService;
    private final ObjectMapper objectMapper;

    @PostMapping("/ask")
    public Result<Map<String, Object>> ask(@Valid @RequestBody UnifiedChatRequest request) {
        AuthUser user = AuthContext.require();
        quotaService.enter(user, "unified");
        Map<String, Object> result = aiClient.unifiedAsk(withTools(request));
        recordTurn(user, request, String.valueOf(result.getOrDefault("answer", "")),
                result.get("intentLabel") == null ? null : String.valueOf(result.get("intentLabel")),
                toolNames(result.get("toolCalls")));
        auditAsk(request, result.get("intentLabel") == null ? null : String.valueOf(result.get("intentLabel")));
        return Result.ok(result);
    }

    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public void askStream(@Valid @RequestBody UnifiedChatRequest request, HttpServletResponse response) {
        AuthUser user = AuthContext.require();
        quotaService.enter(user, "unified_stream");
        auditAsk(request, null);
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        aiClient.streamUnified(withTools(request), response, chunk -> {
            try {
                captured.write(chunk);
            } catch (java.io.IOException ignored) {
                // 旁路复制失败只是少了这次历史，不影响已经转发给浏览器的流
            }
        });
        recordStream(user, request, captured.toString(StandardCharsets.UTF_8));
    }

    /** 应用级工具白名单：应用没配就放行全部工具，配了则只允许列表内的工具。 */
    private UnifiedChatRequest withTools(UnifiedChatRequest request) {
        if (request.appId() == null) {
            return request;
        }
        try {
            var config = appConfigService.resolve(request.appId(), AuthContext.require().tenantId());
            return request.withToolAllow(config.toolNames());
        } catch (RuntimeException e) {
            // 应用解析失败不阻断问答，按全部工具放行，避免误伤
            return request;
        }
    }

    /** 新会话：透传到 AI 服务清空该会话的三份记忆，不占模型配额；业务侧历史保留。 */
    @PostMapping("/session/reset")
    public Result<Map<String, Object>> resetSession(@RequestBody Map<String, String> body) {
        AuthContext.require();
        String sessionId = body == null ? null : body.get("sessionId");
        if (sessionId == null || sessionId.isBlank()) {
            throw new com.example.aikb.common.BizException(400, "sessionId 不能为空");
        }
        aiClient.resetMemory(sessionId);
        return Result.ok(Map.of("sessionId", sessionId, "cleared", true));
    }

    // ---------------- 会话历史落库 ----------------

    /** 问答审计：只记模式、会话与问题摘要，不落完整正文，避免审计表变成聊天记录。 */
    private void auditAsk(UnifiedChatRequest request, String intent) {
        String question = request.message();
        String brief = question.length() <= 60 ? question : question.substring(0, 60) + "…";
        String detail = "mode=" + (request.mode() == null ? "auto" : request.mode())
                + "，session=" + request.sessionId()
                + (intent == null ? "" : "，意图=" + intent)
                + "，问题=" + brief;
        auditService.record(AuditService.CHAT_ASK, request.sessionId(), detail, true);
    }

    private void recordTurn(AuthUser user, UnifiedChatRequest request, String answer,
                            String intent, List<String> tools) {
        try {
            chatHistoryService.recordTurn(user.tenantId(), user.username(), request.sessionId(),
                    request.message(), answer, intent, tools);
        } catch (RuntimeException e) {
            log.warn("会话历史落库失败 session={}：{}", request.sessionId(), e.getMessage());
        }
    }

    /**
     * 流式回答不在业务侧再拼一次，而是解析旁路复制的 SSE：
     * route 事件拿意图，delta 事件拼正文，done 事件补工具调用。
     */
    private void recordStream(AuthUser user, UnifiedChatRequest request, String sse) {
        if (sse == null || sse.isBlank()) {
            return;
        }
        String intent = null;
        List<String> tools = new ArrayList<>();
        StringBuilder answer = new StringBuilder();
        for (String block : sse.split("\n\n")) {
            String event = null;
            String data = null;
            for (String line : block.split("\n")) {
                if (line.startsWith("event:")) {
                    event = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    data = line.substring(5).trim();
                }
            }
            if (data == null || data.isEmpty()) {
                continue;
            }
            try {
                JsonNode node = objectMapper.readTree(data);
                if ("route".equals(event) && node.hasNonNull("intentLabel")) {
                    intent = node.get("intentLabel").asText();
                } else if ("delta".equals(event) && node.hasNonNull("text")) {
                    answer.append(node.get("text").asText());
                } else if ("done".equals(event)) {
                    if (node.hasNonNull("intentLabel")) {
                        intent = node.get("intentLabel").asText();
                    }
                    if (answer.length() == 0 && node.hasNonNull("answer")) {
                        answer.append(node.get("answer").asText());
                    }
                    if (node.has("toolCalls")) {
                        node.get("toolCalls").forEach(call -> {
                            if (call.hasNonNull("toolName")) {
                                String name = call.get("toolName").asText();
                                if (!tools.contains(name)) {
                                    tools.add(name);
                                }
                            }
                        });
                    }
                }
            } catch (Exception ignored) {
                // 单个事件解析失败不影响整体历史记录
            }
        }
        recordTurn(user, request, answer.toString(), intent, tools);
    }

    private List<String> toolNames(Object toolCalls) {
        List<String> names = new ArrayList<>();
        if (toolCalls instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map && map.get("toolName") != null) {
                    String name = String.valueOf(map.get("toolName"));
                    if (!names.contains(name)) {
                        names.add(name);
                    }
                }
            }
        }
        return names;
    }
}
