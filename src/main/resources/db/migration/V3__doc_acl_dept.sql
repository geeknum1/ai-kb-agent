-- 文档级权限：增加部门（DEPT）维度
-- doc_acl.subject_type 由 VARCHAR(16) 承载，新增 DEPT 取值无需改表；
-- 这里补的是"用户归属部门"，让 DEPT 授权有可匹配的依据。
ALTER TABLE sys_user
    ADD COLUMN dept VARCHAR(64) NULL COMMENT '部门编码，文档授权 DEPT 主体按此匹配' AFTER role;

CREATE INDEX idx_sys_user_dept ON sys_user (dept);
