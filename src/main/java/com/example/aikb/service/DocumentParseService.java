package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.common.BizException;
import com.example.aikb.config.AiProperties;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.rag.ChunkPiece;
import com.example.aikb.rag.ChunkVector;
import com.example.aikb.rag.Chunker;
import com.example.aikb.rag.EmbeddingClient;
import com.example.aikb.rag.EmbeddingText;
import com.example.aikb.rag.HashUtil;
import com.example.aikb.rag.TextCleaner;
import com.example.aikb.rag.TextExtractor;
import com.example.aikb.rag.VectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 文档解析与入库。当前用本地线程池异步执行；接入 RabbitMQ 时把 submit 改为发消息、
 * 消费者调用 process 即可，业务逻辑不变。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentParseService {

    private final DocumentDocMapper documentDocMapper;
    private final DocChunkMapper docChunkMapper;
    private final TextExtractor textExtractor;
    private final TextCleaner textCleaner;
    private final Chunker chunker;
    private final EmbeddingClient embeddingClient;
    private final VectorStore vectorStore;
    private final AiProperties aiProperties;

    @Async("docParseExecutor")
    public void submit(Long docId) {
        try {
            process(docId);
        } catch (Exception e) {
            log.error("异步解析失败，docId={}", docId, e);
        }
    }

    public void process(Long docId) {
        DocumentDoc document = documentDocMapper.selectById(docId);
        if (document == null) {
            log.warn("待解析文档不存在，docId={}", docId);
            return;
        }
        document.setStatus("PARSING");
        document.setErrorMessage(null);
        document.setUpdateTime(LocalDateTime.now());
        documentDocMapper.updateById(document);

        try {
            byte[] bytes = Files.readAllBytes(Paths.get(document.getStoragePath()));
            String text = textCleaner.clean(textExtractor.extract(document.getFileName(), bytes));
            AiProperties.Rag rag = aiProperties.getRag();
            if (text.length() < rag.getMinChunkLength()) {
                throw new BizException(400, "文档内容过短（少于 " + rag.getMinChunkLength() + " 字），无法构建知识库");
            }

            List<ChunkPiece> pieces = chunker.chunk(text, rag.getChunkSize(), rag.getChunkOverlap(),
                    rag.getChunkStrategy());
            if (pieces.isEmpty()) {
                throw new BizException(400, "文档切片结果为空");
            }

            Set<String> seenHashes = loadExistingHashes(document.getTenantId());
            List<DocChunk> rows = new ArrayList<>(pieces.size());
            int skipped = 0;
            for (ChunkPiece piece : pieces) {
                String content = textCleaner.clean(piece.text());
                if (content.length() < rag.getMinChunkLength()) {
                    skipped++;
                    continue;
                }
                String hash = HashUtil.sha256Hex(textCleaner.normalize(content));
                if (!seenHashes.add(hash)) {
                    skipped++;
                    continue;
                }
                DocChunk chunk = new DocChunk();
                chunk.setDocId(document.getId());
                chunk.setChunkIndex(rows.size());
                chunk.setSectionTitle(piece.sectionTitle());
                chunk.setContent(content);
                chunk.setContentHash(hash);
                chunk.setCharCount(content.length());
                chunk.setTenantId(document.getTenantId());
                chunk.setCreateTime(LocalDateTime.now());
                docChunkMapper.insert(chunk);
                rows.add(chunk);
            }
            if (rows.isEmpty()) {
                throw new BizException(400, "文档内容与知识库已有切片重复，或全部为过短片段，未入库");
            }

            List<ChunkVector> vectors = new ArrayList<>(rows.size());
            for (DocChunk row : rows) {
                float[] vector = embeddingClient.embed(
                        EmbeddingText.of(document.getFileName(), row.getSectionTitle(), row.getContent()));
                vectors.add(new ChunkVector(row.getId(), document.getId(), row.getChunkIndex(),
                        document.getFileName(), row.getSectionTitle(), row.getContent(),
                        document.getTenantId(), vector));
            }
            vectorStore.addAll(vectors);

            document.setChunkCount(rows.size());
            document.setStatus("READY");
            document.setUpdateTime(LocalDateTime.now());
            documentDocMapper.updateById(document);
            log.info("文档入库完成：{}，租户 {}，切片 {} 条，跳过 {} 条",
                    document.getFileName(), document.getTenantId(), rows.size(), skipped);
        } catch (Exception e) {
            markFailed(document, e);
            if (e instanceof BizException bizException) {
                throw bizException;
            }
            log.error("文档处理失败：{}", document.getFileName(), e);
            throw new BizException(500, "文档处理失败：" + e.getMessage());
        }
    }

    private Set<String> loadExistingHashes(String tenantId) {
        List<DocChunk> chunks = docChunkMapper.selectList(new LambdaQueryWrapper<DocChunk>()
                .eq(DocChunk::getTenantId, tenantId)
                .select(DocChunk::getContentHash));
        Set<String> hashes = new HashSet<>(chunks.size());
        for (DocChunk chunk : chunks) {
            if (chunk.getContentHash() != null) {
                hashes.add(chunk.getContentHash());
            }
        }
        return hashes;
    }

    private void markFailed(DocumentDoc document, Exception error) {
        docChunkMapper.delete(new LambdaQueryWrapper<DocChunk>().eq(DocChunk::getDocId, document.getId()));
        vectorStore.removeByDocId(document.getId());
        document.setStatus("FAILED");
        document.setChunkCount(0);
        String message = error == null || error.getMessage() == null
                ? "解析失败" : error.getMessage();
        document.setErrorMessage(message.length() <= 500 ? message : message.substring(0, 500));
        document.setUpdateTime(LocalDateTime.now());
        documentDocMapper.updateById(document);
    }
}
