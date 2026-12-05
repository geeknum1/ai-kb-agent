package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.dto.HitTestRequest;
import com.example.aikb.model.dto.HitTestVO;
import com.example.aikb.service.RagService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 命中测试：不生成回答，只返回召回与打分，用于调参与排查。
 */
@RestController
@RequestMapping("/api/hit-test")
@RequiredArgsConstructor
public class HitTestController {

    private final RagService ragService;

    @PostMapping
    public Result<List<HitTestVO>> test(@Valid @RequestBody HitTestRequest request) {
        String tenantId = AuthContext.require().tenantId();
        List<HitTestVO> hits = ragService.hitTest(request.question(), request.appId(),
                        request.kbId(), request.topK(), tenantId)
                .stream()
                .map(hit -> new HitTestVO(hit.chunk().chunkId(), hit.chunk().docId(), request.kbId(),
                        hit.chunk().fileName(), hit.chunk().sectionTitle(), hit.chunk().chunkIndex(),
                        hit.score(), hit.semanticScore(), hit.lexicalScore(), hit.chunk().text()))
                .toList();
        return Result.ok(hits);
    }
}
