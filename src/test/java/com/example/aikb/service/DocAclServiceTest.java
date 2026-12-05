package com.example.aikb.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.example.aikb.auth.AuthUser;
import com.example.aikb.mapper.DocAclMapper;
import com.example.aikb.mapper.DocumentDocMapper;
import com.example.aikb.model.entity.DocAcl;
import com.example.aikb.model.entity.DocumentDoc;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocAclServiceTest {

    private DocAclMapper aclMapper;
    private DocumentDocMapper documentMapper;
    private DocAclService service;

    private final AuthUser normalUser = new AuthUser(2L, "zhangsan", "张三", "east", "USER");
    private final AuthUser admin = new AuthUser(1L, "admin", "管理员", "east", "ADMIN");

    @BeforeEach
    void setUp() {
        aclMapper = mock(DocAclMapper.class);
        documentMapper = mock(DocumentDocMapper.class);
        service = new DocAclService(aclMapper, documentMapper, mock(AuditService.class));
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of());
    }

    @Test
    void documentsWithoutAclAreVisible() {
        List<Long> visible = service.filterVisible(List.of(1L, 2L, 3L), normalUser);
        assertEquals(List.of(1L, 2L, 3L), visible);
    }

    @Test
    void documentRestrictedToOtherUserIsHidden() {
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of(acl(1L, "USER", "lisi")));

        List<Long> visible = service.filterVisible(List.of(1L, 2L), normalUser);

        assertEquals(List.of(2L), visible);
    }

    @Test
    void documentGrantedToCurrentUserIsVisible() {
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of(acl(1L, "USER", "zhangsan")));

        List<Long> visible = service.filterVisible(List.of(1L, 2L), normalUser);

        assertEquals(List.of(1L, 2L), visible);
    }

    @Test
    void documentGrantedToRoleIsVisible() {
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of(acl(1L, "ROLE", "USER")));

        assertEquals(List.of(1L), service.filterVisible(List.of(1L), normalUser));
    }

    @Test
    void adminSeesEverythingEvenWhenRestricted() {
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of(acl(1L, "USER", "lisi")));

        assertEquals(List.of(1L, 2L), service.filterVisible(List.of(1L, 2L), admin));
    }

    @Test
    void nullDocIdsFallsBackToTenantDocuments() {
        DocumentDoc document = new DocumentDoc();
        document.setId(7L);
        document.setTenantId("east");
        when(documentMapper.selectList(any(Wrapper.class))).thenReturn(List.of(document));
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of(acl(7L, "ROLE", "ADMIN")));

        // 普通用户：唯一文档被限制给 ADMIN 角色，结果应为空
        assertTrue(service.filterVisible(null, normalUser).isEmpty());
        // 管理员：docIds=null 表示不过滤，原样返回
        assertNull(service.filterVisible(null, admin));
    }

    @Test
    void canViewRespectsAcl() {
        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(List.of(acl(9L, "USER", "lisi")));
        assertFalse(service.canView(9L, normalUser));
        assertTrue(service.canView(9L, admin));

        when(aclMapper.selectList(any(Wrapper.class))).thenReturn(new ArrayList<>());
        assertTrue(service.canView(9L, normalUser));
    }

    private static DocAcl acl(Long docId, String type, String value) {
        DocAcl row = new DocAcl();
        row.setDocId(docId);
        row.setTenantId("east");
        row.setSubjectType(type);
        row.setSubjectValue(value);
        return row;
    }
}
