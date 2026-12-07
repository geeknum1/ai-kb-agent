package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.model.dto.HitTestRequest;
import com.example.aikb.model.dto.HitTestVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 命中测试：不生成回答，只返回召回与打分，用于调参与排查。链路走独立 AI 服务。
 */
@RestController
@RequestMapping("/api/hit-test")
@RequiredArgsConstructor
public class HitTestController {

    private final AiClient aiClient;

    @PostMapping
    public Result<List<HitTestVO>> test(@Valid @RequestBody HitTestRequest request) {
        return Result.ok(aiClient.hitTest(request));
    }
}