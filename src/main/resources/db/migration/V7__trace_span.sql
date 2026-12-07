-- 轻量分布式追踪：一次请求在各服务的分段耗时（不引 OTel，先自己落库）
-- start_epoch_ms 用绝对毫秒，跨服务按系统时钟对齐；查询时换算成相对首个 span 的偏移
CREATE TABLE IF NOT EXISTS trace_span (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    trace_id VARCHAR(64) NOT NULL,
    service VARCHAR(32) NOT NULL,
    name VARCHAR(80) NOT NULL,
    start_epoch_ms BIGINT NOT NULL,
    duration_ms INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'OK',
    attrs VARCHAR(500) DEFAULT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    KEY idx_trace_span_trace (trace_id, start_epoch_ms),
    KEY idx_trace_span_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
