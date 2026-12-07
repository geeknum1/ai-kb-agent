-- 电商业务域：商品 / 客户 / 订单 / 售后 / 审批 / 业务规则
CREATE TABLE IF NOT EXISTS biz_product (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    sku VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    category VARCHAR(64),
    price DECIMAL(12,2) NOT NULL DEFAULT 0,
    stock INT NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'ON_SALE',
    tenant_id VARCHAR(32) NOT NULL DEFAULT 'default',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_product_sku (tenant_id, sku)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS biz_customer (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(64) NOT NULL,
    phone VARCHAR(32),
    level VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    total_orders INT NOT NULL DEFAULT 0,
    total_amount DECIMAL(14,2) NOT NULL DEFAULT 0,
    tags VARCHAR(255),
    tenant_id VARCHAR(32) NOT NULL DEFAULT 'default',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS biz_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_no VARCHAR(64) NOT NULL,
    customer_id BIGINT,
    customer_name VARCHAR(64),
    amount DECIMAL(14,2) NOT NULL DEFAULT 0,
    status VARCHAR(16) NOT NULL DEFAULT 'NEW',
    channel VARCHAR(32),
    remark VARCHAR(255),
    tenant_id VARCHAR(32) NOT NULL DEFAULT 'default',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_order_no (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS biz_order_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_no VARCHAR(64) NOT NULL,
    sku VARCHAR(64) NOT NULL,
    product_name VARCHAR(128),
    price DECIMAL(12,2) NOT NULL DEFAULT 0,
    qty INT NOT NULL DEFAULT 1,
    amount DECIMAL(14,2) NOT NULL DEFAULT 0,
    KEY idx_item_order (order_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS biz_after_sale (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    after_sale_no VARCHAR(64) NOT NULL,
    order_no VARCHAR(64) NOT NULL,
    type VARCHAR(16) NOT NULL DEFAULT 'RETURN',
    reason VARCHAR(255),
    items VARCHAR(500),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    evidence_count INT NOT NULL DEFAULT 0,
    approval_task_no VARCHAR(64),
    amount DECIMAL(14,2) NOT NULL DEFAULT 0,
    tenant_id VARCHAR(32) NOT NULL DEFAULT 'default',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_after_sale_no (after_sale_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS biz_approval_task (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    task_no VARCHAR(64) NOT NULL,
    biz_type VARCHAR(32) NOT NULL,
    biz_no VARCHAR(64) NOT NULL,
    amount DECIMAL(14,2) NOT NULL DEFAULT 0,
    reason VARCHAR(255),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    approver VARCHAR(64),
    tenant_id VARCHAR(32) NOT NULL DEFAULT 'default',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_task_no (task_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS biz_rule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    rule_code VARCHAR(64) NOT NULL,
    title VARCHAR(128) NOT NULL,
    content VARCHAR(1000) NOT NULL,
    category VARCHAR(32),
    enabled TINYINT NOT NULL DEFAULT 1,
    tenant_id VARCHAR(32) NOT NULL DEFAULT 'default',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_rule_code (tenant_id, rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO biz_product (sku, name, category, price, stock, status, tenant_id) VALUES
 ('SKU-A100', '智能保温杯 500ml', '家居', 129.00, 320, 'ON_SALE', 'east'),
 ('SKU-B200', '无线降噪耳机', '数码', 599.00, 88, 'ON_SALE', 'east'),
 ('SKU-C300', '人体工学办公椅', '家居', 1299.00, 24, 'ON_SALE', 'east'),
 ('SKU-D400', '便携榨汁杯', '小家电', 199.00, 150, 'OFF_SALE', 'east'),
 ('SKU-E500', '空气炸锅 4L', '小家电', 349.00, 66, 'ON_SALE', 'east')
ON DUPLICATE KEY UPDATE name = VALUES(name);

INSERT INTO biz_customer (id, name, phone, level, total_orders, total_amount, tags, tenant_id) VALUES
 (1001, '林晓', '13800000001', 'VIP', 12, 8650.00, '高价值,老客', 'east'),
 (1002, '陈默', '13800000002', 'NORMAL', 2, 728.00, '新客', 'east'),
 (1003, '周琪', '13800000003', 'VIP', 21, 15240.00, '高价值,复购稳定', 'east')
ON DUPLICATE KEY UPDATE name = VALUES(name);

INSERT INTO biz_order (order_no, customer_id, customer_name, amount, status, channel, tenant_id, create_time) VALUES
 ('SO20261201001', 1001, '林晓', 599.00, 'SHIPPED', '小程序', 'east', '2026-12-01 10:12:00'),
 ('SO20261202002', 1002, '陈默', 1299.00, 'PAID', 'App', 'east', '2026-12-02 15:30:00'),
 ('SO20261128003', 1003, '周琪', 698.00, 'COMPLETED', '官网', 'east', '2026-11-28 09:05:00')
ON DUPLICATE KEY UPDATE amount = VALUES(amount);

INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount) VALUES
 ('SO20261201001', 'SKU-B200', '无线降噪耳机', 599.00, 1, 599.00),
 ('SO20261202002', 'SKU-C300', '人体工学办公椅', 1299.00, 1, 1299.00),
 ('SO20261128003', 'SKU-E500', '空气炸锅 4L', 349.00, 2, 698.00);

INSERT INTO biz_after_sale (after_sale_no, order_no, type, reason, items, status, evidence_count, amount, tenant_id, create_time) VALUES
 ('AS20261129001', 'SO20261128003', 'RETURN', '炸锅加热有异响', 'SKU-E500 x2', 'APPROVED', 2, 698.00, 'east', '2026-11-29 11:00:00')
ON DUPLICATE KEY UPDATE reason = VALUES(reason);

INSERT INTO biz_rule (rule_code, title, content, category, enabled, tenant_id) VALUES
 ('RETURN_WINDOW', '无理由退货窗口', '签收后 7 天内可申请无理由退货，商品需保持完好、配件齐全。', '售后', 1, 'east'),
 ('REFUND_TIME', '退款到账时效', '审核通过后 3 个工作日原路退回，节假日顺延。', '售后', 1, 'east'),
 ('APPROVAL_THRESHOLD', '退款审批阈值', '单笔退款金额大于等于 500 元需二级审批；500 元以下由客服主管直接审批。', '审批', 1, 'east')
ON DUPLICATE KEY UPDATE content = VALUES(content);