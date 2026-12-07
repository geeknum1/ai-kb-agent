package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.model.dto.HitTestRequest;
import com.example.aikb.model.dto.HitTestVO;
import com.example.aikb.model.dto.KnowledgeBaseRequest;
import com.example.aikb.model.dto.KnowledgeBaseVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 知识库网关：知识库元数据归属独立 AI 服务，业务侧只做权限与配额。
 */
@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final AiClient aiClient;

    @GetMapping
    public Result<List<KnowledgeBaseVO>> list() {
        return Result.ok(aiClient.listKnowledgeBases());
    }

    @PostMapping
    public Result<KnowledgeBaseVO> create(@Valid @RequestBody KnowledgeBaseRequest request) {
        return Result.ok(aiClient.createKnowledgeBase(request));
    }

    @PutMapping("/{id}")
    public Result<KnowledgeBaseVO> update(@PathVariable("id") Long id,
                                          @Valid @RequestBody KnowledgeBaseRequest request) {
        return Result.ok(aiClient.updateKnowledgeBase(id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        aiClient.deleteKnowledgeBase(id);
        return Result.ok();
    }

    @PostMapping("/{id}/hit-test")
    public Result<List<HitTestVO>> hitTest(@PathVariable("id") Long id,
                                           @Valid @RequestBody HitTestRequest request) {
        return Result.ok(aiClient.hitTestInKb(id, request));
    }
}