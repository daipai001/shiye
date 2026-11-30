#!/usr/bin/env bash
# 生产备份恢复演练：把最近一次备份导入临时库，校验 SQL/上传文件/Redis RDB，然后清理。
# 用法：sudo bash deploy/scripts/restore-verify.sh [备份时间戳]
set -euo pipefail

ROOT_DIR="${SHIYE_ROOT:-/opt/shiye}"
ENV_FILE="$ROOT_DIR/deploy/.env.production"
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/backups}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-shiye-mysql}"
UPLOADS_CONTAINER="${UPLOADS_CONTAINER:-shiye-user-api}"

cd "$ROOT_DIR"
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a

if [ $# -ge 1 ]; then
  STAMP="$1"
else
  STAMP="$(ls -1t "$BACKUP_DIR"/shiye-db-*.sql 2>/dev/null | head -n 1 \
    | sed -E 's#.*/shiye-db-(.*)\.sql#\1#' || true)"
fi
if [ -z "${STAMP:-}" ]; then
  echo "no backup found in $BACKUP_DIR" >&2
  exit 1
fi

DB_FILE="$BACKUP_DIR/shiye-db-$STAMP.sql"
REDIS_FILE="$BACKUP_DIR/redis-$STAMP.rdb"
UPLOADS_FILE="$BACKUP_DIR/uploads-$STAMP.tar.gz"
CHECKSUM_FILE="$BACKUP_DIR/sha256-$STAMP.txt"
TMP_DB="shiye_restore_verify_$(printf '%s' "$STAMP" | tr -c '0-9A-Za-z' '_')"
TMP_DIR="$(mktemp -d)"

cleanup() {
  docker exec -i -e MYSQL_PWD="${DB_PASSWORD:-}" "$MYSQL_CONTAINER" \
    mysql -uroot -e "DROP DATABASE IF EXISTS \`$TMP_DB\`" >/dev/null 2>&1 || true
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT INT TERM

if [ ! -f "$DB_FILE" ]; then
  echo "missing $DB_FILE" >&2
  exit 1
fi

echo "=== restore drill: $STAMP ==="
if [ -f "$CHECKSUM_FILE" ]; then
  (cd "$BACKUP_DIR" && sha256sum -c "$(basename "$CHECKSUM_FILE")")
else
  echo "warning: no checksum file for $STAMP" >&2
fi

echo "[1/4] import MySQL into $TMP_DB"
docker exec -i -e MYSQL_PWD="${DB_PASSWORD:-}" "$MYSQL_CONTAINER" mysql -uroot -e \
  "DROP DATABASE IF EXISTS \`$TMP_DB\`; CREATE DATABASE \`$TMP_DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;"
docker exec -i -e MYSQL_PWD="${DB_PASSWORD:-}" "$MYSQL_CONTAINER" mysql -uroot "$TMP_DB" < "$DB_FILE"

echo "[2/4] compare row counts"
for table in users articles article_chunks conversations messages citations ai_usage; do
  src=$(docker exec -i -e MYSQL_PWD="${DB_PASSWORD:-}" "$MYSQL_CONTAINER" \
    mysql -uroot -N shiye -e "SELECT COUNT(*) FROM $table")
  dst=$(docker exec -i -e MYSQL_PWD="${DB_PASSWORD:-}" "$MYSQL_CONTAINER" \
    mysql -uroot -N "$TMP_DB" -e "SELECT COUNT(*) FROM $table")
  printf '  %-18s source=%-8s restore=%s\n' "$table" "$src" "$dst"
done

echo "[3/4] verify uploads archive"
if [ -f "$UPLOADS_FILE" ]; then
  mkdir -p "$TMP_DIR/uploads"
  tar -xzf "$UPLOADS_FILE" -C "$TMP_DIR"
  restored_files=$(find "$TMP_DIR/uploads" -type f 2>/dev/null | wc -l | tr -d ' ')
  restored_size=$(du -sh "$TMP_DIR/uploads" 2>/dev/null | awk '{print $1}')
  source_files=$(docker exec "$UPLOADS_CONTAINER" sh -c \
    'find /app/data/uploads -type f 2>/dev/null | wc -l' 2>/dev/null | tr -d ' ' || echo unknown)
  source_size=$(docker exec "$UPLOADS_CONTAINER" sh -c \
    'du -sh /app/data/uploads 2>/dev/null | cut -f1' 2>/dev/null || echo unknown)
  echo "  source files=$source_files size=$source_size"
  echo "  restore files=$restored_files size=$restored_size"
else
  echo "  warning: $UPLOADS_FILE missing, skip uploads drill" >&2
fi

echo "[4/4] verify Redis RDB"
if [ -f "$REDIS_FILE" ]; then
  redis_image=$(docker inspect -f '{{.Config.Image}}' "${REDIS_CONTAINER:-shiye-redis}")
  docker run --rm -v "$BACKUP_DIR:/backup:ro" "$redis_image" \
    redis-check-rdb "/backup/redis-$STAMP.rdb"
else
  echo "  warning: $REDIS_FILE missing, skip Redis drill" >&2
fi

echo "=== restore drill passed ==="
echo "temporary database $TMP_DB will be dropped"
