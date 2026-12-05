package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.aikb.auth.AuthContext;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.common.BizException;
import com.example.aikb.mapper.DocAclMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocAcl;
import com.example.aikb.model.entity.DocumentDoc;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 文档级访问控制。
 * <p>
 * 语义：**没有授权记录 = 租户内默认可见**（保证存量文档升级后不突然消失）；一旦有记录，
 * 就只有列出的 USER/ROLE 能看到。ADMIN 始终可见，用于审计与排障。
 * <p>
 * 过滤必须下推到检索层（向量检索与关键词召回的 docIds 入参），不能只在列表接口上"藏起来"——
 * 否则用户通过问答接口仍然能把无权文档的内容答出来，等于没有权限。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DocAclService {

    public static final String SUBJECT_USER = "USER";
    public static final String SUBJECT_ROLE = "ROLE";

    private static final int IN_BATCH = 500;

    private final DocAclMapper docAclMapper;
    private final DocumentDocMapper documentDocMapper;
    private final AuditService auditService;

    public record Subject(String type, String value) {
    }

    public record AclView(Long docId, boolean restricted, List<Subject> subjects) {
    }

    public AclView view(Long docId) {
        DocumentDoc document = requireDoc(docId);
        List<Subject> subjects = docAclMapper.selectList(new LambdaQueryWrapper<DocAcl>()
                        .eq(DocAcl::getDocId, docId)
                        .orderByAsc(DocAcl::getId))
                .stream()
                .map(row -> new Subject(row.getSubjectType(), row.getSubjectValue()))
                .toList();
        return new AclView(docId, !subjects.isEmpty(), subjects);
    }

    /**
     * 覆盖式保存：传空列表表示恢复"租户内默认可见"。
     * 之所以不做增量增删，是因为授权页面本身就是整表提交，覆盖语义最不容易出错。
     */
    @Transactional
    public AclView replace(Long docId, List<Subject> subjects) {
        requireAdmin();
        DocumentDoc document = requireDoc(docId);
        Set<Subject> normalized = normalize(subjects);
        docAclMapper.delete(new LambdaQueryWrapper<DocAcl>().eq(DocAcl::getDocId, docId));
        for (Subject subject : normalized) {
            DocAcl row = new DocAcl();
            row.setDocId(docId);
            row.setTenantId(document.getTenantId());
            row.setSubjectType(subject.type());
            row.setSubjectValue(subject.value());
            row.setCreateTime(LocalDateTime.now());
            docAclMapper.insert(row);
        }
        auditService.record(AuditService.DOC_ACL_UPDATE, "acl:" + docId,
                "subjects=" + normalized, true);
        log.info("文档授权更新：docId={}，主体数={}", docId, normalized.size());
        return view(docId);
    }

    /**
     * 取可见文档集合。
     *
     * @param docIds 候选文档；null 表示不限（默认助手场景），此时回退为租户全量文档再过滤
     */
    public List<Long> filterVisible(List<Long> docIds, AuthUser user) {
        if (user == null) {
            return docIds;
        }
        if (user.isAdmin()) {
            return docIds;
        }
        List<Long> candidates = docIds != null ? docIds : tenantDocIds(user.tenantId());
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<Long, List<DocAcl>> aclByDoc = loadAcl(candidates, user.tenantId());
        if (aclByDoc.isEmpty()) {
            return candidates;
        }
        List<Long> visible = new ArrayList<>(candidates.size());
        for (Long docId : candidates) {
            List<DocAcl> rows = aclByDoc.get(docId);
            if (rows == null || rows.isEmpty() || rows.stream().anyMatch(row -> matches(row, user))) {
                visible.add(docId);
            }
        }
        if (visible.size() != candidates.size()) {
            log.debug("文档级权限过滤：候选 {} -> 可见 {}", candidates.size(), visible.size());
        }
        return visible;
    }

    public boolean canView(Long docId, AuthUser user) {
        if (user == null || user.isAdmin()) {
            return true;
        }
        List<DocAcl> rows = docAclMapper.selectList(new LambdaQueryWrapper<DocAcl>()
                .eq(DocAcl::getDocId, docId));
        if (rows.isEmpty()) {
            return true;
        }
        return rows.stream().anyMatch(row -> matches(row, user));
    }

    private Map<Long, List<DocAcl>> loadAcl(List<Long> docIds, String tenantId) {
        Map<Long, List<DocAcl>> result = new HashMap<>();
        for (int start = 0; start < docIds.size(); start += IN_BATCH) {
            List<Long> slice = docIds.subList(start, Math.min(start + IN_BATCH, docIds.size()));
            List<DocAcl> rows = docAclMapper.selectList(new LambdaQueryWrapper<DocAcl>()
                    .eq(DocAcl::getTenantId, tenantId)
                    .in(DocAcl::getDocId, slice));
            for (DocAcl row : rows) {
                result.computeIfAbsent(row.getDocId(), key -> new ArrayList<>()).add(row);
            }
        }
        return result;
    }

    private List<Long> tenantDocIds(String tenantId) {
        return documentDocMapper.selectList(new LambdaQueryWrapper<DocumentDoc>()
                        .eq(DocumentDoc::getTenantId, tenantId))
                .stream().map(DocumentDoc::getId).toList();
    }

    private static boolean matches(DocAcl row, AuthUser user) {
        String value = row.getSubjectValue();
        if (value == null) {
            return false;
        }
        if (SUBJECT_USER.equalsIgnoreCase(row.getSubjectType())) {
            return value.equalsIgnoreCase(user.username());
        }
        if (SUBJECT_ROLE.equalsIgnoreCase(row.getSubjectType())) {
            return value.equalsIgnoreCase(user.role());
        }
        return false;
    }

    private static Set<Subject> normalize(List<Subject> subjects) {
        Set<Subject> result = new LinkedHashSet<>();
        if (subjects == null) {
            return result;
        }
        for (Subject subject : subjects) {
            if (subject == null || subject.type() == null || subject.value() == null) {
                continue;
            }
            String type = subject.type().trim().toUpperCase(Locale.ROOT);
            String value = subject.value().trim();
            if (value.isEmpty()) {
                continue;
            }
            if (!SUBJECT_USER.equals(type) && !SUBJECT_ROLE.equals(type)) {
                throw new BizException(400, "授权主体类型只支持 USER / ROLE：" + subject.type());
            }
            if (value.length() > 64) {
                throw new BizException(400, "授权主体长度不能超过 64：" + value);
            }
            result.add(new Subject(type, value));
        }
        return result;
    }

    private DocumentDoc requireDoc(Long docId) {
        DocumentDoc document = documentDocMapper.selectById(docId);
        String tenantId = AuthContext.require().tenantId();
        if (document == null || !tenantId.equals(document.getTenantId())) {
            throw new BizException(404, "文档不存在：" + docId);
        }
        return document;
    }

    private static void requireAdmin() {
        if (!AuthContext.require().isAdmin()) {
            throw new BizException(403, "仅管理员可以修改文档授权");
        }
    }
}
