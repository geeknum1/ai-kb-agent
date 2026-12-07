package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.model.dto.AgentChatRequest;
import com.example.aikb.model.dto.AgentChatResponse;
import com.example.aikb.service.AiQuotaService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 网关：业务侧负责鉴权与限流，编排与工具调用在独立 AI 服务，
 * 工具回调再由 AI 服务打回业务系统 /internal/tools/**。
 */
@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AiClient aiClient;
    private final AiQuotaService quotaService;

    @PostMapping("/chat")
    public Result<AgentChatResponse> chat(@Valid @RequestBody AgentChatRequest request) {
        quotaService.enter(AuthContext.require(), "agent");
        return Result.ok(aiClient.agentChat(request));
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public void chatStream(@Valid @RequestBody AgentChatRequest request, HttpServletResponse response) {
        quotaService.enter(AuthContext.require(), "agent_stream");
        aiClient.streamAgentChat(request, response);
    }
}
