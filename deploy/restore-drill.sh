#!/usr/bin/env bash
# Mucha 知识库备份恢复演练：把最近一次备份还原到临时库，逐表比对行数后清理。
#
# 用法：
#   bash deploy/restore-drill.sh                 # 读 /opt/ai-kb-agent/.env，用最新备份文件
#   BACKUP_DIR=./backups bash deploy/restore-drill.sh
#   SKIP_PGVECTOR=1 bash deploy/restore-drill.sh # 只演练 MySQL
#   KEEP=1 bash deploy/restore-drill.sh          # 保留演练库，便于人工抽查
#
# 环境变量（不设则从 .env 读）：
#   MYSQL_CONTAINER / PG_CONTAINER / MYSQL_ROOT_PASSWORD / PGVECTOR_PASSWORD /
#   MYSQL_DATABASE（默认 ai_kb）/ DRILL_DATABASE（默认 ${MYSQL_DATABASE}_drill）
#
# 退出码：0 全部一致；1 有表行数不一致；2 备份缺失或还原失败。
set -uo pipefail

APP_DIR="${APP_DIR:-/opt/ai-kb-agent}"
BACKUP_DIR="${BACKUP_DIR:-/opt/ai-kb-backups}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-ai-kb-mysql}"
PG_CONTAINER="${PG_CONTAINER:-ai-kb-pgvector}"
MYSQL_DATABASE="${MYSQL_DATABASE:-ai_kb}"
DRILL_DATABASE="${DRILL_DATABASE:-${MYSQL_DATABASE}_drill}"
PG_DRILL_DATABASE="${PG_DRILL_DATABASE:-${MYSQL_DATABASE}_drill}"

if [ -z "${MYSQL_ROOT_PASSWORD:-}" ] && [ -f "$APP_DIR/.env" ]; then
    set -a
    # shellcheck disable=SC1091
    source "$APP_DIR/.env"
    set +a
fi
MYSQL_ROOT_PASSWORD="${MYSQL_ROOT_PASSWORD:-${MYSQL_PASSWORD:-}}"
PGVECTOR_PASSWORD="${PGVECTOR_PASSWORD:-${PG_PASSWORD:-}}"

fail() { echo "[drill][FAIL] $*"; exit "${2:-2}"; }
log() { echo "[drill] $*"; }

[ -n "$MYSQL_ROOT_PASSWORD" ] || fail "MYSQL_ROOT_PASSWORD 未设置（检查 $APP_DIR/.env）"

mysql_dump="$(ls -1t "$BACKUP_DIR"/mysql-*.sql.gz 2>/dev/null | head -n1 || true)"
[ -n "$mysql_dump" ] || fail "未找到 MySQL 备份文件：$BACKUP_DIR/mysql-*.sql.gz"

cleanup() {
    if [ "${KEEP:-0}" != "1" ]; then
        docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" \
            mysql -uroot -e "DROP DATABASE IF EXISTS \`$DRILL_DATABASE\`" >/dev/null 2>&1 || true
        if [ "${SKIP_PGVECTOR:-0}" != "1" ]; then
            docker exec -e PGPASSWORD="$PGVECTOR_PASSWORD" "$PG_CONTAINER" \
                psql -U kb_user -d postgres -c "DROP DATABASE IF EXISTS \"$PG_DRILL_DATABASE\"" >/dev/null 2>&1 || true
        fi
        rm -f "$tmp_sql"
    fi
}
tmp_sql="$(mktemp -t aikb-drill-XXXXXX.sql)"
trap cleanup EXIT

log "备份文件：$mysql_dump（$(du -h "$mysql_dump" | cut -f1)）"
gzip -dc "$mysql_dump" > "$tmp_sql" || fail "解压失败"

log "建演练库 $DRILL_DATABASE"
docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" \
    mysql -uroot -e "DROP DATABASE IF EXISTS \`$DRILL_DATABASE\`; CREATE DATABASE \`$DRILL_DATABASE\` DEFAULT CHARACTER SET utf8mb4" \
    || fail "建库失败"

log "还原中…"
docker exec -i -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" \
    mysql -uroot "$DRILL_DATABASE" < "$tmp_sql" || fail "还原失败"

if [ -n "${TABLES:-}" ]; then
    table_list="$TABLES"
else
    table_list="$(docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" \
        mysql -uroot -N -B -e \
        "SELECT table_name FROM information_schema.tables WHERE table_schema='$MYSQL_DATABASE' AND table_type='BASE TABLE' ORDER BY table_name")" \
        || fail "读取表清单失败"
fi

mismatch=0
for t in $table_list; do
    q="SELECT COUNT(*) FROM \`$t\`"
    live="$(docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" mysql -uroot -N -B -e "$q" "$MYSQL_DATABASE" 2>/dev/null || echo ERR)"
    drill="$(docker exec -e MYSQL_PWD="$MYSQL_ROOT_PASSWORD" "$MYSQL_CONTAINER" mysql -uroot -N -B -e "$q" "$DRILL_DATABASE" 2>/dev/null || echo ERR)"
    if [ "$live" = "ERR" ] || [ "$drill" = "ERR" ]; then
        log "  $t: 查询失败（live=$live drill=$drill）"
        mismatch=1
    elif [ "$live" != "$drill" ]; then
        log "  $t: 不一致 live=$live drill=$drill"
        mismatch=1
    else
        log "  $t: $live 行 OK"
    fi
done

if [ "${SKIP_PGVECTOR:-0}" != "1" ]; then
    pg_dump_file="$(ls -1t "$BACKUP_DIR"/pgvector-*.sql.gz 2>/dev/null | head -n1 || true)"
    if [ -z "$pg_dump_file" ]; then
        log "  未找到 pgvector 备份，跳过向量库演练"
    else
        live_vec="$(docker exec -e PGPASSWORD="$PGVECTOR_PASSWORD" "$PG_CONTAINER" \
            psql -U kb_user -d ai_kb -tAc "SELECT COUNT(*) FROM ai_kb_chunks" 2>/dev/null || echo ERR)"
        docker exec -e PGPASSWORD="$PGVECTOR_PASSWORD" "$PG_CONTAINER" \
            psql -U kb_user -d postgres -c "DROP DATABASE IF EXISTS \"$PG_DRILL_DATABASE\"" >/dev/null 2>&1 || true
        docker exec -e PGPASSWORD="$PGVECTOR_PASSWORD" "$PG_CONTAINER" \
            psql -U kb_user -d postgres -c "CREATE DATABASE \"$PG_DRILL_DATABASE\"" >/dev/null || fail "建向量演练库失败"
        tmp_pg="$(mktemp -t aikb-drill-pg-XXXXXX.sql)"
        gzip -dc "$pg_dump_file" > "$tmp_pg"
        docker exec -i -e PGPASSWORD="$PGVECTOR_PASSWORD" "$PG_CONTAINER" \
            psql -q -U kb_user -d "$PG_DRILL_DATABASE" < "$tmp_pg" >/dev/null 2>&1 || fail "向量库还原失败"
        drill_vec="$(docker exec -e PGPASSWORD="$PGVECTOR_PASSWORD" "$PG_CONTAINER" \
            psql -U kb_user -d "$PG_DRILL_DATABASE" -tAc "SELECT COUNT(*) FROM ai_kb_chunks" 2>/dev/null || echo ERR)"
        rm -f "$tmp_pg"
        if [ "$live_vec" = "$drill_vec" ] && [ "$live_vec" != "ERR" ]; then
            log "  ai_kb_chunks: $live_vec 条 OK"
        else
            log "  ai_kb_chunks: 不一致 live=$live_vec drill=$drill_vec"
            mismatch=1
        fi
    fi
fi

if [ "$mismatch" -ne 0 ]; then
    log "结论：FAIL（存在不一致，备份不可直接用于恢复）"
    exit 1
fi

log "结论：PASS（备份可还原且行数一致）"
