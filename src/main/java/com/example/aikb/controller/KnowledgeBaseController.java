package com.example.aikb.controller;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.common.Result;
import com.example.aikb.model.dto.HitTestRequest;
import com.example.aikb.model.dto.HitTestVO;
import com.example.aikb.model.dto.KnowledgeBaseRequest;
import com.example.aikb.model.dto.KnowledgeBaseVO;
import com.example.aikb.service.KnowledgeBaseService;
import com.example.aikb.service.RagService;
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

@RestController
@RequestMapping("/api/kb")
@RequiredArgsConstructor
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBaseService;
    private final RagService ragService;

    @GetMapping
    public Result<List<KnowledgeBaseVO>> list() {
        return Result.ok(knowledgeBaseService.list());
    }

    @PostMapping
    public Result<KnowledgeBaseVO> create(@Valid @RequestBody KnowledgeBaseRequest request) {
        return Result.ok(knowledgeBaseService.create(request));
    }

    @PutMapping("/{id}")
    public Result<KnowledgeBaseVO> update(@PathVariable("id") Long id,
                                          @Valid @RequestBody KnowledgeBaseRequest request) {
        return Result.ok(knowledgeBaseService.update(id, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        knowledgeBaseService.delete(id);
        return Result.ok();
    }

    @PostMapping("/{id}/hit-test")
    public Result<List<HitTestVO>> hitTest(@PathVariable("id") Long id,
                                           @Valid @RequestBody HitTestRequest request) {
        knowledgeBaseService.requireOwned(id);
        String tenantId = AuthContext.require().tenantId();
        List<HitTestVO> hits = ragService.hitTest(request.question(), null, id, request.topK(), tenantId)
                .stream()
                .map(hit -> new HitTestVO(hit.chunk().chunkId(), hit.chunk().docId(), id,
                        hit.chunk().fileName(), hit.chunk().sectionTitle(), hit.chunk().chunkIndex(),
                        hit.score(), hit.semanticScore(), hit.lexicalScore(), hit.chunk().text()))
                .toList();
        return Result.ok(hits);
    }
}
