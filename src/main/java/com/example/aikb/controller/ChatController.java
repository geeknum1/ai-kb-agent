package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.common.StreamTaskDispatcher;
import com.example.aikb.model.dto.AskRequest;
import com.example.aikb.model.dto.AskResponse;
import com.example.aikb.service.RagService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatController {

    private final RagService ragService;
    private final StreamTaskDispatcher streamTaskDispatcher;

    @PostMapping("/ask")
    public Result<AskResponse> ask(@RequestBody @Valid AskRequest request) {
        return Result.ok(ragService.ask(request));
    }

    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter askStream(@RequestBody @Valid AskRequest request) {
        SseEmitter emitter = new SseEmitter(180_000L);
        emitter.onTimeout(emitter::complete);
        streamTaskDispatcher.submit(() -> ragService.streamAsk(request, emitter));
        return emitter;
    }
}
