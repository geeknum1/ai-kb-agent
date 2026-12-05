CREATE TABLE IF NOT EXISTS document_doc (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    file_name VARCHAR(255) NOT NULL,
    file_type VARCHAR(32),
    file_size BIGINT,
    content_hash VARCHAR(64),
    chunk_count INT DEFAULT 0,
    status VARCHAR(32),
    storage_path VARCHAR(512),
    uploader VARCHAR(64),
    tenant_id VARCHAR(64) DEFAULT 'east',
    kb_id BIGINT NOT NULL DEFAULT 1,
    error_message VARCHAR(512),
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_doc_hash (content_hash),
    KEY idx_doc_name (file_name),
    KEY idx_doc_tenant (tenant_id),
    KEY idx_doc_kb (kb_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS doc_chunk (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    doc_id BIGINT NOT NULL,
    chunk_index INT,
    section_title VARCHAR(255),
    content LONGTEXT,
    content_hash VARCHAR(64),
    char_count INT,
    tenant_id VARCHAR(64) DEFAULT 'east',
    enabled TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME,
    KEY idx_chunk_doc_id (doc_id),
    KEY idx_chunk_hash (content_hash),
    KEY idx_chunk_tenant (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS kb_knowledge_base (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    tenant_id VARCHAR(64) DEFAULT 'east',
    create_time DATETIME,
    update_time DATETIME,
    UNIQUE KEY uk_kb_name_tenant (tenant_id, name)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS kb_app (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(128) NOT NULL,
    description VARCHAR(512),
    system_prompt TEXT,
    prompt_variables TEXT,
    version INT NOT NULL DEFAULT 1,
    top_k INT NOT NULL DEFAULT 5,
    min_score DOUBLE NOT NULL DEFAULT 0.2,
    recall_top_n INT NOT NULL DEFAULT 50,
    hybrid_enabled TINYINT NOT NULL DEFAULT 1,
    semantic_weight DOUBLE NOT NULL DEFAULT 0.45,
    lexical_weight DOUBLE NOT NULL DEFAULT 0.55,
    kb_ids VARCHAR(512),
    daily_request_limit INT,
    daily_token_limit INT,
    api_key VARCHAR(64),
    tenant_id VARCHAR(64) DEFAULT 'east',
    status TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME,
    update_time DATETIME,
    KEY idx_app_tenant (tenant_id),
    UNIQUE KEY uk_app_key (api_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS retrieval_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64),
    scene VARCHAR(32),
    app_id BIGINT,
    kb_id BIGINT,
    tenant_id VARCHAR(64),
    user_id VARCHAR(64),
    question VARCHAR(500),
    hit_count INT,
    top_score DOUBLE,
    elapsed_ms INT,
    sources TEXT,
    create_time DATETIME,
    KEY idx_retrieval_time (create_time),
    KEY idx_retrieval_app (app_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS kb_app_version (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    app_id BIGINT NOT NULL,
    version INT NOT NULL,
    system_prompt TEXT,
    prompt_variables TEXT,
    created_by VARCHAR(64),
    create_time DATETIME,
    UNIQUE KEY uk_app_version (app_id, version),
    KEY idx_version_app (app_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS tool_call_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64),
    session_id VARCHAR(128),
    user_id VARCHAR(64),
    tenant_id VARCHAR(64),
    tool_name VARCHAR(64),
    args VARCHAR(500),
    result_summary VARCHAR(500),
    success TINYINT,
    elapsed_ms INT,
    create_time DATETIME,
    KEY idx_tool_user (user_id),
    KEY idx_tool_session (session_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sys_user (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    display_name VARCHAR(64),
    tenant_id VARCHAR(64) DEFAULT 'east',
    role VARCHAR(32) DEFAULT 'USER',
    status TINYINT DEFAULT 1,
    create_time DATETIME,
    update_time DATETIME,
    UNIQUE KEY uk_user_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS audit_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64),
    user_id VARCHAR(64),
    tenant_id VARCHAR(64),
    action VARCHAR(64) NOT NULL,
    target VARCHAR(128),
    detail VARCHAR(1000),
    ip VARCHAR(64),
    success TINYINT,
    create_time DATETIME,
    KEY idx_audit_user (user_id),
    KEY idx_audit_action (action),
    KEY idx_audit_time (create_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS llm_call_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    request_id VARCHAR(64),
    session_id VARCHAR(128),
    user_id VARCHAR(64),
    tenant_id VARCHAR(64),
    scene VARCHAR(32),
    model VARCHAR(64),
    prompt_tokens INT,
    completion_tokens INT,
    total_tokens INT,
    cost DECIMAL(12, 6),
    success TINYINT,
    elapsed_ms INT,
    create_time DATETIME,
    KEY idx_llm_user (user_id),
    KEY idx_llm_time (create_time)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- 文档级访问控制：没有记录 = 租户内所有可见用户都能看；有记录 = 仅列出的用户/角色可见。
-- 单独建表而不是在 document_doc 上加列，是因为授权对象是多对多的（一篇文档可授权给多个角色/用户）。
CREATE TABLE IF NOT EXISTS doc_acl (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    doc_id BIGINT NOT NULL,
    tenant_id VARCHAR(64) NOT NULL,
    subject_type VARCHAR(16) NOT NULL,
    subject_value VARCHAR(64) NOT NULL,
    create_time DATETIME,
    UNIQUE KEY uk_doc_acl (doc_id, subject_type, subject_value),
    KEY idx_doc_acl_doc (doc_id),
    KEY idx_doc_acl_tenant (tenant_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
