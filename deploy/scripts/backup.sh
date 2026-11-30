#!/usr/bin/env sh
set -eu

BACKUP_DIR="${BACKUP_DIR:-$(dirname "$0")/../backups}"
KEEP_DAYS="${KEEP_DAYS:-7}"
DB_HOST="${DB_HOST:-127.0.0.1}"
DB_PORT="${DB_PORT:-3306}"
DB_NAME="${DB_NAME:-shiye}"
DB_USERNAME="${DB_USERNAME:-root}"
REDIS_HOST="${REDIS_HOST:-127.0.0.1}"
REDIS_PORT="${REDIS_PORT:-6379}"
REDIS_CONTAINER="${REDIS_CONTAINER:-shiye-redis}"

mkdir -p "$BACKUP_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
DB_FILE="$BACKUP_DIR/shiye-db-$STAMP.sql"
REDIS_FILE="$BACKUP_DIR/redis-$STAMP.rdb"

MYSQL_PWD="${DB_PASSWORD:-}" mysqldump \
  --host="$DB_HOST" --port="$DB_PORT" --user="$DB_USERNAME" \
  --single-transaction --routines --triggers --no-tablespaces \
  --default-character-set=utf8mb4 \
  --result-file="$DB_FILE" "$DB_NAME"

if command -v redis-cli >/dev/null 2>&1; then
  if [ -n "${REDIS_PASSWORD:-}" ]; then
    REDISCLI_AUTH="$REDIS_PASSWORD" redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" --rdb "$REDIS_FILE"
  else
    redis-cli -h "$REDIS_HOST" -p "$REDIS_PORT" --rdb "$REDIS_FILE"
  fi
elif command -v docker >/dev/null 2>&1; then
  # 生产主机不一定安装 redis-cli；通过容器内执行 SAVE + docker cp 备份。
  docker exec "$REDIS_CONTAINER" redis-cli SAVE >/dev/null
  docker cp "$REDIS_CONTAINER:/data/dump.rdb" "$REDIS_FILE"
else
  echo "warning: redis-cli/docker not found, skip redis backup" >&2
fi

find "$BACKUP_DIR" -type f -mtime +"$KEEP_DAYS" -delete

echo "backup completed:"
echo "  $DB_FILE"
echo "  $REDIS_FILE"
