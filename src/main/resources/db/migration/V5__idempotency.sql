-- 工具写操作幂等表：同一个幂等键在 24 小时内只允许真正执行一次
CREATE TABLE IF NOT EXISTS biz_idempotency (
    idem_key VARCHAR(128) NOT NULL PRIMARY KEY,
    tool VARCHAR(64) NOT NULL,
    response TEXT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_idem_create (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;