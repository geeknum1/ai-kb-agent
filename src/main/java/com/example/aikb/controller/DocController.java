package com.example.aikb.controller;

import com.example.aikb.common.Result;
import com.example.aikb.model.dto.ChunkStatusRequest;
import com.example.aikb.model.dto.ChunkUpdateRequest;
import com.example.aikb.model.dto.ChunkVO;
import com.example.aikb.model.dto.DocVO;
import com.example.aikb.service.ChunkAdminService;
import com.example.aikb.service.DocumentService;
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

@RestController
@RequestMapping("/api/doc")
@RequiredArgsConstructor
public class DocController {

    private final DocumentService documentService;
    private final ChunkAdminService chunkAdminService;

    @PostMapping("/upload")
    public Result<DocVO> upload(@RequestParam("file") MultipartFile file,
                                @RequestParam(value = "kbId", required = false) Long kbId) {
        return Result.ok(documentService.upload(file, kbId));
    }

    @GetMapping("/list")
    public Result<List<DocVO>> list(@RequestParam(value = "kbId", required = false) Long kbId) {
        return Result.ok(documentService.list(kbId));
    }

    @GetMapping("/{id}/chunks")
    public Result<List<ChunkVO>> chunks(@PathVariable("id") Long id) {
        return Result.ok(documentService.listChunks(id));
    }

    @PostMapping("/{id}/reparse")
    public Result<DocVO> reparse(@PathVariable("id") Long id) {
        return Result.ok(documentService.reparse(id));
    }

    @PutMapping("/chunk/{chunkId}")
    public Result<ChunkVO> updateChunk(@PathVariable("chunkId") Long chunkId,
                                       @Valid @RequestBody ChunkUpdateRequest request) {
        return Result.ok(chunkAdminService.updateContent(chunkId, request.content()));
    }

    @PutMapping("/chunk/{chunkId}/status")
    public Result<ChunkVO> updateChunkStatus(@PathVariable("chunkId") Long chunkId,
                                             @Valid @RequestBody ChunkStatusRequest request) {
        return Result.ok(chunkAdminService.setEnabled(chunkId, request.enabled()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        documentService.delete(id);
        return Result.ok();
    }
}
