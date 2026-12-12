package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.infra.AiClient;
import com.example.aikb.model.dto.ChunkStatusRequest;
import com.example.aikb.model.dto.ChunkUpdateRequest;
import com.example.aikb.model.dto.ChunkVO;
import com.example.aikb.model.dto.DocVO;
import com.example.aikb.service.AuditService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 文档网关：上传落到 AI 服务的解析/切片/向量库，业务侧不再持有文档表。
 */
@RestController
@RequestMapping("/api/doc")
@RequiredArgsConstructor
public class DocController {

    private final AiClient aiClient;
    private final AuditService auditService;

    @PostMapping("/upload")
    public Result<DocVO> upload(@RequestParam("file") MultipartFile file,
                                @RequestParam(value = "kbId", required = false) Long kbId) {
        DocVO doc = aiClient.upload(file, kbId);
        auditService.record(AuditService.DOC_UPLOAD, doc == null ? null : String.valueOf(doc.id()),
                "上传文档 " + file.getOriginalFilename() + "，大小=" + file.getSize() + "B", true);
        return Result.ok(doc);
    }

    @GetMapping("/list")
    public Result<List<DocVO>> list(@RequestParam(value = "kbId", required = false) Long kbId) {
        return Result.ok(aiClient.listDocs(kbId));
    }

    @GetMapping("/{id}/chunks")
    public Result<List<ChunkVO>> chunks(@PathVariable("id") Long id) {
        return Result.ok(aiClient.listChunks(id));
    }

    @PostMapping("/{id}/reparse")
    public Result<DocVO> reparse(@PathVariable("id") Long id) {
        return Result.ok(aiClient.reparse(id));
    }

    @PutMapping("/chunk/{chunkId}")
    public Result<ChunkVO> updateChunk(@PathVariable("chunkId") Long chunkId,
                                       @Valid @RequestBody ChunkUpdateRequest request) {
        return Result.ok(aiClient.updateChunk(chunkId, request));
    }

    @PutMapping("/chunk/{chunkId}/status")
    public Result<ChunkVO> updateChunkStatus(@PathVariable("chunkId") Long chunkId,
                                             @Valid @RequestBody ChunkStatusRequest request) {
        return Result.ok(aiClient.updateChunkStatus(chunkId, request));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        aiClient.deleteDoc(id);
        return Result.ok();
    }
}