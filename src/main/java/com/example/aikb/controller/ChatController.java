package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.model.dto.AskRequest;
import com.example.aikb.model.dto.AskResponse;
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
 * 知识库问答网关：限流、配额、鉴权、审计在业务侧完成，检索与生成在独立 AI 服务。
 */
@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final AiClient aiClient;
    private final AiQuotaService quotaService;

    @PostMapping("/ask")
    public Result<AskResponse> ask(@RequestBody @Valid AskRequest request) {
        quotaService.enter(AuthContext.require(), "rag");
        return Result.ok(aiClient.ask(request));
    }

    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public void askStream(@RequestBody @Valid AskRequest request, HttpServletResponse response) {
        quotaService.enter(AuthContext.require(), "rag_stream");
        aiClient.streamAsk(request, response);
    }
}
