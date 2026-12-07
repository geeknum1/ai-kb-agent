-- 修复：biz_approval_task.remark 在 V4 建表时遗漏。
-- 老库靠 SchemaMigrator/手工 ALTER 补过，新库与生产没有这一列，
-- 审批查询（queryPendingTasks）会报 Unknown column 'remark'。
-- MySQL 8 不支持 ADD COLUMN IF NOT EXISTS，用 information_schema 做幂等判断。
SET @has_column := (
    SELECT COUNT(*) FROM information_schema.columns
    WHERE table_schema = DATABASE()
      AND table_name = 'biz_approval_task'
      AND column_name = 'remark'
);
SET @ddl := IF(@has_column = 0,
    'ALTER TABLE biz_approval_task ADD COLUMN remark VARCHAR(255) NULL AFTER approver',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
