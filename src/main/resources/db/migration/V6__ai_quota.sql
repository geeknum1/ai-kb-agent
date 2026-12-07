-- AI 配额策略：按租户控制每日调用次数与 Token 额度
-- 真相在业务系统（Redis 计数），AI 服务只做快速失败判断与用量上报
CREATE TABLE IF NOT EXISTS ai_quota_policy (
    id INT AUTO_INCREMENT PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    daily_request_limit INT NOT NULL DEFAULT 200,
    daily_token_limit INT NOT NULL DEFAULT 200000,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_quota_tenant (tenant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO ai_quota_policy (tenant_id, daily_request_limit, daily_token_limit, enabled)
VALUES ('default', 200, 200000, 1),
       ('demo', 100, 100000, 1)
ON DUPLICATE KEY UPDATE tenant_id = tenant_id;
