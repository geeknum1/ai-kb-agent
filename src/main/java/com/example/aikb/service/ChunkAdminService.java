package com.example.aikb.service;

import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.dto.ChunkVO;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.rag.ChunkVector;
import com.example.aikb.rag.EmbeddingClient;
import com.example.aikb.rag.EmbeddingText;
import com.example.aikb.rag.HashUtil;
import com.example.aikb.rag.TextCleaner;
import com.example.aikb.rag.VectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 分段治理：编辑内容后重新向量化，停用后从向量库删除，启用后重建。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChunkAdminService {

    private final DocChunkMapper docChunkMapper;
    private final DocumentDocMapper documentDocMapper;
    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;
    private final TextCleaner textCleaner;
    private final AiProperties aiProperties;
    private final AuditService auditService;

    @Transactional
    public ChunkVO updateContent(Long chunkId, String content) {
        DocChunk chunk = requireChunk(chunkId);
        DocumentDoc document = requireDocument(chunk.getDocId());
        if (content == null || content.isBlank()) {
            throw new BizException(400, "分段内容不能为空");
        }
        String cleaned = textCleaner.clean(content);
        int minLength = aiProperties.getRag().getMinChunkLength();
        if (cleaned.length() < minLength) {
            throw new BizException(400, "分段内容过短（少于 " + minLength + " 字）");
        }
        chunk.setContent(cleaned);
        chunk.setCharCount(cleaned.length());
        chunk.setContentHash(HashUtil.sha256Hex(textCleaner.normalize(cleaned)));
        docChunkMapper.updateById(chunk);
        if (Boolean.TRUE.equals(chunk.getEnabled())) {
            refreshVector(chunk, document);
        }
        auditService.record(AuditService.CHUNK_UPDATE, "chunk:" + chunk.getId(),
                "doc=" + chunk.getDocId() + ", chars=" + cleaned.length(), true);
        return toVO(chunk);
    }

    @Transactional
    public ChunkVO setEnabled(Long chunkId, boolean enabled) {
        DocChunk chunk = requireChunk(chunkId);
        DocumentDoc document = requireDocument(chunk.getDocId());
        chunk.setEnabled(enabled);
        docChunkMapper.updateById(chunk);
        if (enabled) {
            refreshVector(chunk, document);
        } else {
            vectorStore.removeByChunkIds(List.of(chunk.getId()));
        }
        auditService.record(AuditService.CHUNK_STATUS_CHANGE, "chunk:" + chunk.getId(),
                "doc=" + chunk.getDocId() + ", enabled=" + enabled, true);
        return toVO(chunk);
    }

    private void refreshVector(DocChunk chunk, DocumentDoc document) {
        float[] vector = embeddingClient.embed(
                EmbeddingText.of(document.getFileName(), chunk.getSectionTitle(), chunk.getContent()));
        vectorStore.removeByChunkIds(List.of(chunk.getId()));
        vectorStore.addAll(List.of(new ChunkVector(chunk.getId(), chunk.getDocId(), chunk.getChunkIndex(),
                document.getFileName(), chunk.getSectionTitle(), chunk.getContent(),
                chunk.getTenantId(), vector)));
    }

    private DocChunk requireChunk(Long chunkId) {
        DocChunk chunk = docChunkMapper.selectById(chunkId);
        if (chunk == null) {
            throw new BizException(404, "分段不存在：" + chunkId);
        }
        return chunk;
    }

    private DocumentDoc requireDocument(Long docId) {
        DocumentDoc document = documentDocMapper.selectById(docId);
        if (document == null) {
            throw new BizException(404, "文档不存在：" + docId);
        }
        AuthUser user = AuthContext.require();
        if (!user.isAdmin() && !user.tenantId().equals(document.getTenantId())) {
            throw new BizException(404, "文档不存在：" + docId);
        }
        return document;
    }

    private static ChunkVO toVO(DocChunk chunk) {
        return new ChunkVO(chunk.getId(), chunk.getChunkIndex(), chunk.getSectionTitle(),
                chunk.getContent().length(), preview(chunk.getContent(), 80),
                chunk.getContent(), chunk.getEnabled());
    }

    private static String preview(String text, int maxLength) {
        String oneLine = text.replaceAll("\\s+", " ");
        return oneLine.length() <= maxLength ? oneLine : oneLine.substring(0, maxLength) + "...";
    }
}
