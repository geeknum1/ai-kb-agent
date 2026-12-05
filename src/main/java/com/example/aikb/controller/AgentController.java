package com.example.aikb.controller;

import com.example.aikb.agent.AgentService;
import com.example.aikb.common.Result;
import com.example.aikb.common.StreamTaskDispatcher;
import com.example.aikb.model.dto.AgentChatRequest;
import com.example.aikb.model.dto.AgentChatResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/agent")
@RequiredArgsConstructor
public class AgentController {

    private final AgentService agentService;
    private final StreamTaskDispatcher streamTaskDispatcher;

    @PostMapping("/chat")
    public Result<AgentChatResponse> chat(@RequestBody @Valid AgentChatRequest request) {
        return Result.ok(agentService.chat(request));
    }

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody @Valid AgentChatRequest request) {
        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(emitter::complete);
        streamTaskDispatcher.submit(() -> agentService.streamChat(request, emitter));
        return emitter;
    }
}
