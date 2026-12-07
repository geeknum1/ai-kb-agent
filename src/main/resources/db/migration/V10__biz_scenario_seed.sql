-- 真实运营场景补充数据：覆盖多状态订单、售后审批闭环、库存预警、多租户隔离。
-- 所有语句幂等，重复执行不产生重复记录（依赖各表唯一键或 NOT EXISTS 守卫）。
-- 租户 east 为演示主租户；west 只放最小样本，用于验证租户隔离。

-- 1) 商品：补充缺货、低库存、下架三类场景
INSERT INTO biz_product (sku, name, category, price, stock, status, tenant_id) VALUES
 ('SKU-F600', '智能门锁 指纹款', '家居', 1899.00, 0, 'ON_SALE', 'east'),
 ('SKU-G700', '便携胶囊咖啡机', '小家电', 899.00, 12, 'ON_SALE', 'east'),
 ('SKU-H800', '记忆棉护颈枕', '家居', 259.00, 5, 'ON_SALE', 'east'),
 ('SKU-I900', '桌面空气净化器', '小家电', 749.00, 40, 'OFF_SALE', 'east')
ON DUPLICATE KEY UPDATE name = VALUES(name);

-- 2) 客户：补充高价值、新客、价格敏感三类画像
INSERT INTO biz_customer (id, name, phone, level, total_orders, total_amount, tags, tenant_id) VALUES
 (1004, '李娜', '13900000004', 'VIP', 8, 4320.00, '高价值,母婴', 'east'),
 (1005, '王强', '13900000005', 'NORMAL', 1, 199.00, '新客,价格敏感', 'east'),
 (1006, '赵敏', '13900000006', 'NORMAL', 3, 1047.00, '复购,易敏感', 'east')
ON DUPLICATE KEY UPDATE name = VALUES(name);

-- 3) 订单：覆盖待支付/待发货/已发货/已完成/已取消，含超 7 天与高额售后样本
INSERT INTO biz_order (order_no, customer_id, customer_name, amount, status, channel, tenant_id, create_time) VALUES
 ('SO20261203004', 1001, '林晓', 1899.00, 'NEW', '小程序', 'east', '2026-12-03 09:20:00'),
 ('SO20261203005', 1004, '李娜', 899.00, 'PAID', 'App', 'east', '2026-12-03 11:05:00'),
 ('SO20261204006', 1006, '赵敏', 259.00, 'SHIPPED', '官网', 'east', '2026-12-04 14:40:00'),
 ('SO20261125007', 1005, '王强', 199.00, 'COMPLETED', '小程序', 'east', '2026-11-25 10:00:00'),
 ('SO20261130008', 1003, '周琪', 2298.00, 'COMPLETED', 'App', 'east', '2026-11-30 16:10:00'),
 ('SO20261206009', 1002, '陈默', 349.00, 'CANCELLED', '官网', 'east', '2026-12-06 09:15:00'),
 ('SO20261206010', 1004, '李娜', 599.00, 'PAID', 'App', 'east', '2026-12-06 20:30:00'),
 ('SO20261207011', 1001, '林晓', 129.00, 'SHIPPED', '小程序', 'east', '2026-12-07 08:05:00')
ON DUPLICATE KEY UPDATE amount = VALUES(amount);

-- 4) 订单明细：表上只有普通索引，用 NOT EXISTS 防重
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261203004', 'SKU-F600', '智能门锁 指纹款', 1899.00, 1, 1899.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261203004');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261203005', 'SKU-G700', '便携胶囊咖啡机', 899.00, 1, 899.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261203005');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261204006', 'SKU-H800', '记忆棉护颈枕', 259.00, 1, 259.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261204006');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261125007', 'SKU-D400', '便携榨汁杯', 199.00, 1, 199.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261125007');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261130008', 'SKU-C300', '人体工学办公椅', 1299.00, 1, 1299.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261130008');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261130008', 'SKU-G700', '便携胶囊咖啡机', 899.00, 1, 899.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261130008' AND sku = 'SKU-G700');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261206009', 'SKU-E500', '空气炸锅 4L', 349.00, 1, 349.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261206009');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261206010', 'SKU-B200', '无线降噪耳机', 599.00, 1, 599.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261206010');
INSERT INTO biz_order_item (order_no, sku, product_name, price, qty, amount)
SELECT 'SO20261207011', 'SKU-A100', '智能保温杯 500ml', 129.00, 1, 129.00 FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM biz_order_item WHERE order_no = 'SO20261207011');

-- 5) 审批任务：覆盖待审批、已通过
INSERT INTO biz_approval_task (task_no, biz_type, biz_no, amount, reason, status, approver, remark, tenant_id, create_time) VALUES
 ('AP20261130100101', 'AFTER_SALE', 'SO20261130008', 2298.00, 'NO_REASON 7 天无理由，金额超 500 元', 'PENDING', 'agent', '高额售后待二级审批', 'east', '2026-11-30 17:02:00'),
 ('AP20261201100102', 'AFTER_SALE', 'SO20261201001', 599.00, 'QUALITY 耳机异响', 'APPROVED', 'admin', '已确认质量问题，同意退货', 'east', '2026-12-01 11:20:00'),
 ('AP20261206100103', 'AFTER_SALE', 'SO20261206010', 599.00, 'NO_REASON 7 天无理由', 'PENDING', 'agent', '客户未提供凭证，等补充', 'east', '2026-12-06 21:10:00')
ON DUPLICATE KEY UPDATE amount = VALUES(amount), remark = VALUES(remark);

-- 6) 售后单：待审批、已通过两类，其中一单关联审批任务形成闭环
INSERT INTO biz_after_sale (after_sale_no, order_no, type, reason, items, status, evidence_count, approval_task_no, amount, tenant_id, create_time) VALUES
 ('AS20261204001', 'SO20261204006', 'RETURN', 'QUALITY 护颈枕有异味', '记忆棉护颈枕 x1', 'PENDING', 2, NULL, 259.00, 'east', '2026-12-04 18:30:00'),
 ('AS20261130002', 'SO20261130008', 'RETURN', 'NO_REASON 7 天无理由', '办公椅 x1；咖啡机 x1', 'PENDING', 1, 'AP20261130100101', 2298.00, 'east', '2026-11-30 17:00:00')
ON DUPLICATE KEY UPDATE reason = VALUES(reason), status = VALUES(status);

-- 7) 业务规则：补充发票、发货时效、大促口径、VIP 服务、数据导出（V4 已有的三条不改写）
INSERT INTO biz_rule (rule_code, title, content, category, enabled, tenant_id) VALUES
 ('INVOICE_RULE', '发票开具规则', '订单完成后 30 天内可申请电子普票；专票需提供完整开票资料，审核 2 个工作日。', '财务', 1, 'east'),
 ('LOGISTICS_SLA', '发货时效承诺', '现货订单付款后 48 小时内发货；预售、定制商品按商品页承诺时间执行。', '履约', 1, 'east'),
 ('PROMO_2026_DEC', '双十二大促售后口径', '大促期间订单退货窗口仍为 7 天；物流延迟导致的超时退货按质量问题处理，不占无理由额度。', '大促', 1, 'east'),
 ('VIP_SERVICE', 'VIP 客户服务标准', 'VIP 客户咨询 2 小时内首次响应；售后工单优先处理，可申请专属客服跟进。', '服务', 1, 'east'),
 ('DATA_EXPORT', '数据导出合规', '客户手机号、地址等个人信息导出需部门负责人审批，导出文件保留 7 天后自动清理。', '合规', 1, 'east')
ON DUPLICATE KEY UPDATE content = VALUES(content);

-- 8) 第二租户最小样本：用于验证租户隔离，与 east 无任何数据交集
INSERT INTO biz_product (sku, name, category, price, stock, status, tenant_id) VALUES
 ('SKU-W100', '西北专供礼盒', '食品', 299.00, 60, 'ON_SALE', 'west')
ON DUPLICATE KEY UPDATE name = VALUES(name);
INSERT INTO biz_customer (id, name, phone, level, total_orders, total_amount, tags, tenant_id) VALUES
 (2001, '马涛', '13700000001', 'NORMAL', 1, 299.00, '西北区域', 'west')
ON DUPLICATE KEY UPDATE name = VALUES(name);
INSERT INTO biz_order (order_no, customer_id, customer_name, amount, status, channel, tenant_id, create_time) VALUES
 ('SO20261207021', 2001, '马涛', 299.00, 'PAID', '小程序', 'west', '2026-12-07 09:40:00')
ON DUPLICATE KEY UPDATE amount = VALUES(amount);
