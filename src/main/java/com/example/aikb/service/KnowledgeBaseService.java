package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.DocChunkMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.mapper.KnowledgeBaseMapper;
import com.example.aikb.model.dto.KnowledgeBaseRequest;
import com.example.aikb.model.dto.KnowledgeBaseVO;
import com.example.aikb.model.entity.DocChunk;
import com.example.aikb.model.entity.DocumentDoc;
import com.example.aikb.model.entity.KnowledgeBase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class KnowledgeBaseService {

    private static final String DEFAULT_KB_NAME = "默认知识库";

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DocumentDocMapper documentDocMapper;
    private final DocChunkMapper docChunkMapper;
    private final AuditService auditService;

    public List<KnowledgeBaseVO> list() {
        String tenantId = AuthContext.require().tenantId();
        List<KnowledgeBase> bases = knowledgeBaseMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getTenantId, tenantId)
                .orderByAsc(KnowledgeBase::getId));
        List<KnowledgeBaseVO> result = new ArrayList<>(bases.size());
        for (KnowledgeBase base : bases) {
            result.add(toVO(base));
        }
        return result;
    }

    @Transactional
    public KnowledgeBaseVO create(KnowledgeBaseRequest request) {
        requireAdmin();
        AuthUser user = AuthContext.require();
        String name = request.name().trim();
        Long exists = knowledgeBaseMapper.selectCount(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getTenantId, user.tenantId())
                .eq(KnowledgeBase::getName, name));
        if (exists != null && exists > 0) {
            throw new BizException(400, "知识库名称已存在：" + name);
        }
        KnowledgeBase base = new KnowledgeBase();
        base.setName(name);
        base.setDescription(request.description());
        base.setTenantId(user.tenantId());
        base.setCreateTime(LocalDateTime.now());
        base.setUpdateTime(LocalDateTime.now());
        knowledgeBaseMapper.insert(base);
        auditService.record(AuditService.KB_CREATE, "kb:" + base.getId(), "name=" + name, true);
        return toVO(base);
    }

    @Transactional
    public KnowledgeBaseVO update(Long id, KnowledgeBaseRequest request) {
        requireAdmin();
        KnowledgeBase base = requireOwned(id);
        String name = request.name().trim();
        Long exists = knowledgeBaseMapper.selectCount(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getTenantId, base.getTenantId())
                .eq(KnowledgeBase::getName, name)
                .ne(KnowledgeBase::getId, id));
        if (exists != null && exists > 0) {
            throw new BizException(400, "知识库名称已存在：" + name);
        }
        base.setName(name);
        base.setDescription(request.description());
        base.setUpdateTime(LocalDateTime.now());
        knowledgeBaseMapper.updateById(base);
        auditService.record(AuditService.KB_UPDATE, "kb:" + base.getId(), "name=" + name, true);
        return toVO(base);
    }

    @Transactional
    public void delete(Long id) {
        requireAdmin();
        KnowledgeBase base = requireOwned(id);
        Long docs = documentDocMapper.selectCount(new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getKbId, id));
        if (docs != null && docs > 0) {
            throw new BizException(400, "知识库下仍有 " + docs + " 篇文档，请先移动或删除");
        }
        knowledgeBaseMapper.deleteById(base.getId());
        auditService.record(AuditService.KB_DELETE, "kb:" + base.getId(), "name=" + base.getName(), true);
    }

    public KnowledgeBase requireOwned(Long id) {
        KnowledgeBase base = knowledgeBaseMapper.selectById(id);
        if (base == null) {
            throw new BizException(404, "知识库不存在：" + id);
        }
        String tenantId = AuthContext.require().tenantId();
        if (!tenantId.equals(base.getTenantId())) {
            throw new BizException(404, "知识库不存在：" + id);
        }
        return base;
    }

    public Long defaultKbId(String tenantId) {
        List<KnowledgeBase> bases = knowledgeBaseMapper.selectList(new LambdaQueryWrapper<KnowledgeBase>()
                .eq(KnowledgeBase::getTenantId, tenantId)
                .eq(KnowledgeBase::getName, DEFAULT_KB_NAME)
                .orderByAsc(KnowledgeBase::getId)
                .last("LIMIT 1"));
        if (!bases.isEmpty()) {
            return bases.get(0).getId();
        }
        KnowledgeBase base = new KnowledgeBase();
        base.setName(DEFAULT_KB_NAME);
        base.setDescription("系统默认知识库");
        base.setTenantId(tenantId);
        base.setCreateTime(LocalDateTime.now());
        base.setUpdateTime(LocalDateTime.now());
        knowledgeBaseMapper.insert(base);
        return base.getId();
    }

    /**
     * 将知识库集合解析为文档 id 集合；kbIds 为空返回 null 表示不做文档范围过滤。
     */
    public List<Long> docIdsOfKbs(List<Long> kbIds, String tenantId) {
        if (kbIds == null || kbIds.isEmpty()) {
            return null;
        }
        List<DocumentDoc> docs = documentDocMapper.selectList(new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getTenantId, tenantId)
                .in(DocumentDoc::getKbId, kbIds)
                .select(DocumentDoc::getId));
        return docs.stream().map(DocumentDoc::getId).toList();
    }

    private KnowledgeBaseVO toVO(KnowledgeBase base) {
        Long docCount = documentDocMapper.selectCount(new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getKbId, base.getId()));
        List<Long> docIds = documentDocMapper.selectList(new LambdaQueryWrapper<DocumentDoc>()
                .eq(DocumentDoc::getKbId, base.getId())
                .select(DocumentDoc::getId)).stream().map(DocumentDoc::getId).toList();
        long chunkCount = 0;
        if (!docIds.isEmpty()) {
            Long count = docChunkMapper.selectCount(new LambdaQueryWrapper<DocChunk>()
                    .in(DocChunk::getDocId, docIds));
            chunkCount = count == null ? 0 : count;
        }
        return new KnowledgeBaseVO(base.getId(), base.getName(), base.getDescription(), base.getTenantId(),
                docCount == null ? 0 : docCount.intValue(), (int) chunkCount, base.getCreateTime());
    }

    private void requireAdmin() {
        if (!AuthContext.require().isAdmin()) {
            throw new BizException(403, "需要管理员权限");
        }
    }
}
