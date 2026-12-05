#!/usr/bin/env bash
# Mucha 知识库每日备份：MySQL + pgvector + 上传文件，保留 7 天。
# 安装位置：/opt/ai-kb-agent/backup.sh，由 /etc/cron.d/ai-kb-backup 每日 03:15 触发。
set -euo pipefail

APP_DIR="/opt/ai-kb-agent"
BACKUP_DIR="/opt/ai-kb-backups"
STAMP="$(date +%Y%m%d-%H%M%S)"

mkdir -p "$BACKUP_DIR"

# 读取 compose 使用的环境变量
set -a
# shellcheck disable=SC1091
source "$APP_DIR/.env"
set +a

echo "[$(date '+%F %T')] backup start"

docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" ai-kb-mysql \
    mysqldump -uroot --single-transaction --routines --triggers ai_kb \
    | gzip > "$BACKUP_DIR/mysql-$STAMP.sql.gz"

docker exec -e PGPASSWORD="$PGVECTOR_PASSWORD" ai-kb-pgvector \
    pg_dump -U kb_user -d ai_kb \
    | gzip > "$BACKUP_DIR/pgvector-$STAMP.sql.gz"

docker run --rm \
    -v ai-kb-agent_uploads-data:/data:ro \
    -v "$BACKUP_DIR":/backup \
    alpine:3.20 tar czf "/backup/uploads-$STAMP.tar.gz" -C /data .

# 仅保留最近 7 天
find "$BACKUP_DIR" -type f -mtime +7 -delete

echo "[$(date '+%F %T')] backup done: $BACKUP_DIR/*-$STAMP.*"
