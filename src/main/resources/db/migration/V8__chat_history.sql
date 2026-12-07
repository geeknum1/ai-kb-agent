-- 会话历史（业务侧持久化）
-- 分工：Redis 存「模型短期记忆」（上下文窗口、带 TTL，丢了不影响回看）；
--       MySQL 存「可回看的历史」（会话标题、每轮问答、意图、工具，供列表与回放）。
CREATE TABLE IF NOT EXISTS chat_session (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    title VARCHAR(128) DEFAULT NULL,
    last_message VARCHAR(255) DEFAULT NULL,
    message_count INT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_chat_session (tenant_id, user_id, session_id),
    KEY idx_chat_session_update (tenant_id, user_id, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS chat_message (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id VARCHAR(64) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT,
    intent VARCHAR(32) DEFAULT NULL,
    tool_names VARCHAR(255) DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_chat_message_session (tenant_id, user_id, session_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
