package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.dto.ChunkVO;
import com.example.aikb.model.dto.DocVO;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.rag.TextExtractor;
import com.example.aikb.rag.VectorStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class DocumentService {

    private static final Set<String> ALLOWED_EXTENSIONS =
            Set.of("txt", "md", "markdown", "pdf", "doc", "docx", "xlsx",
                    "png", "jpg", "jpeg", "bmp", "webp");

    private final DocumentDocMapper documentDocMapper;
    private final DocChunkMapper docChunkMapper;
    private final DocumentParseService documentParseService;
    private final VectorStore vectorStore;
    private final AuditService auditService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final UploadStorage uploadStorage;
    private final DocAclService docAclService;

    @Value("${app.doc-parse.async:true}")
    private boolean asyncParse;

    public DocVO upload(MultipartFile file, Long kbId) {
        if (file == null || file.isEmpty()) {
            throw new BizException(400, "上传文件为空");
        }
        AuthUser authUser = AuthContext.require();
        Long effectiveKbId = kbId == null ? knowledgeBaseService.defaultKbId(authUser.tenantId())
                : knowledgeBaseService.requireOwned(kbId).getId();
        String originalName = StringUtils.cleanPath(
                file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename());
        String extension = TextExtractor.extensionOf(originalName);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new BizException(400,
                    "仅支持文档与图片文件：txt/md/pdf/doc/docx/xlsx/png/jpg/jpeg/bmp/webp");
        }
        String effectiveUploader = authUser.username();
        String effectiveTenant = authUser.tenantId();

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BizException(500, "读取上传文件失败：" + e.getMessage());
        }

        // 内容级去重：同租户同内容哈希直接复用已有文档，避免重复文档绕过文档权限、稀释检索结果。
        // 必须在「同名替换」之前判断，否则同名同内容上传会先把旧文档删掉，去重永远命不中。
        String contentHash = com.example.aikb.rag.HashUtil.sha256Hex(bytes);
        List<DocumentDoc> sameContent = documentDocMapper.selectList(
                new LambdaQueryWrapper<DocumentDoc>()
                        .eq(DocumentDoc::getTenantId, effectiveTenant)
                        .eq(DocumentDoc::getContentHash, contentHash)
                        .in(DocumentDoc::getStatus, List.of("PENDING", "PROCESSING", "READY"))
                        .orderByAsc(DocumentDoc::getId)
                        .last("LIMIT 1"));
        if (!sameContent.isEmpty()) {
            DocumentDoc existing = sameContent.get(0);
            auditService.record(AuditService.DOC_DEDUP, "doc:" + existing.getId(),
                    "file=" + originalName + ", hash=" + contentHash, true);
            log.info("相同内容已存在，跳过入库：tenant={}，已有 docId={}，上传文件={}",
                    effectiveTenant, existing.getId(), originalName);
            return toVO(existing);
        }

        // 同一租户同名文档重复上传：先清理旧切片与旧向量，避免新旧内容混杂
        removeExistingDocument(originalName, effectiveUploader, effectiveTenant);

        String storedName = uploadStorage.store(extension, bytes);

        DocumentDoc document = new DocumentDoc();
        document.setFileName(originalName);
        document.setFileType(extension);
        document.setFileSize((long) bytes.length);
        document.setChunkCount(0);
        document.setStatus("PENDING");
        document.setStoragePath(storedName);
        document.setContentHash(contentHash);
        document.setUploader(effectiveUploader);
        document.setTenantId(effectiveTenant);
        document.setKbId(effectiveKbId);
        document.setCreateTime(LocalDateTime.now());
        document.setUpdateTime(LocalDateTime.now());
        documentDocMapper.insert(document);

        if (asyncParse) {
            documentParseService.submit(document.getId());
            log.info("文档已进入异步解析队列，docId={}，tenant={}", document.getId(), effectiveTenant);
        } else {
            documentParseService.process(document.getId());
        }

        DocumentDoc latest = documentDocMapper.selectById(document.getId());
        return toVO(latest == null ? document : latest);
    }

    public List<DocVO> list(Long kbId) {
        String tenantId = AuthContext.require().tenantId();
        LambdaQueryWrapper<DocumentDoc> wrapper = new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getTenantId, tenantId);
        if (kbId != null) {
            wrapper.eq(DocumentDoc::getKbId, kbId);
        }
        wrapper.orderByDesc(DocumentDoc::getCreateTime);
        List<DocumentDoc> documents = documentDocMapper.selectList(wrapper);
        // 列表也要按文档权限过滤：否则无权用户能通过文件名、切片数推断受限文档的存在
        Set<Long> visible = new java.util.HashSet<>(
                docAclService.filterVisible(documents.stream().map(DocumentDoc::getId).toList(),
                        AuthContext.require()));
        return documents.stream()
                .filter(document -> visible.contains(document.getId()))
                .map(this::toVO)
                .toList();
    }

    public List<ChunkVO> listChunks(Long docId) {
        requireDocument(docId);
        if (!docAclService.canView(docId, AuthContext.require())) {
            throw new BizException(404, "文档不存在：" + docId);
        }
        List<DocChunk> chunks = docChunkMapper.selectList(new LambdaQueryWrapper<DocChunk>()
                .eq(DocChunk::getDocId, docId)
                .orderByAsc(DocChunk::getChunkIndex));
        return chunks.stream()
                .map(c -> new ChunkVO(c.getId(), c.getChunkIndex(), c.getSectionTitle(),
                        c.getContent().length(), preview(c.getContent(), 80),
                        c.getContent(), c.getEnabled()))
                .toList();
    }

    public void delete(Long docId) {
        DocumentDoc document = requireDocument(docId);
        deleteInternal(document);
        auditService.record(AuditService.DOC_DELETE, String.valueOf(docId),
                "file=" + document.getFileName() + ", tenant=" + document.getTenantId()
                        + ", chunks=" + document.getChunkCount(), true);
    }

    public DocVO reparse(Long docId) {
        DocumentDoc document = requireDocument(docId);
        docChunkMapper.delete(new LambdaQueryWrapper<DocChunk>().eq(DocChunk::getDocId, docId));
        vectorStore.removeByDocId(docId);
        document.setStatus("PENDING");
        document.setChunkCount(0);
        document.setUpdateTime(LocalDateTime.now());
        documentDocMapper.updateById(document);

        if (asyncParse) {
            documentParseService.submit(docId);
        } else {
            documentParseService.process(docId);
        }
        DocumentDoc latest = documentDocMapper.selectById(docId);
        return toVO(latest == null ? document : latest);
    }

    private void deleteInternal(DocumentDoc document) {
        docChunkMapper.delete(new LambdaQueryWrapper<DocChunk>().eq(DocChunk::getDocId, document.getId()));
        vectorStore.removeByDocId(document.getId());
        documentDocMapper.deleteById(document.getId());
        uploadStorage.deleteQuietly(document.getStoragePath());
    }

    private void removeExistingDocument(String fileName, String uploader, String tenantId) {
        List<DocumentDoc> existing = documentDocMapper.selectList(new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getFileName, fileName)
                .eq(DocumentDoc::getUploader, uploader)
                .eq(DocumentDoc::getTenantId, tenantId));
        for (DocumentDoc document : existing) {
            log.info("检测到同名文档重新上传，清理旧数据：{} (id={})", fileName, document.getId());
            deleteInternal(document);
        }
    }

    private DocumentDoc requireDocument(Long docId) {
        DocumentDoc document = documentDocMapper.selectById(docId);
        if (document == null) {
            throw new BizException(404, "文档不存在：" + docId);
        }
        AuthUser authUser = AuthContext.require();
        if (!authUser.isAdmin() && !authUser.tenantId().equals(document.getTenantId())) {
            // 不暴露其他租户文档是否存在
            throw new BizException(404, "文档不存在：" + docId);
        }
        return document;
    }

    private DocVO toVO(DocumentDoc document) {
        return new DocVO(document.getId(), document.getFileName(), document.getFileType(),
                document.getFileSize(), document.getChunkCount(), document.getStatus(),
                document.getUploader(), document.getTenantId(), document.getKbId(),
                document.getErrorMessage(), document.getCreateTime());
    }

    private static String preview(String text, int maxLength) {
        String oneLine = text.replaceAll("\\s+", " ");
        return oneLine.length() <= maxLength ? oneLine : oneLine.substring(0, maxLength) + "...";
    }
}

