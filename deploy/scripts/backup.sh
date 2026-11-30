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
UPLOADS_CONTAINER="${UPLOADS_CONTAINER:-shiye-user-api}"
UPLOADS_PATH="${UPLOADS_PATH:-/app/data/uploads}"
BACKUP_UPLOADS="${BACKUP_UPLOADS:-true}"

mkdir -p "$BACKUP_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
DB_FILE="$BACKUP_DIR/shiye-db-$STAMP.sql"
REDIS_FILE="$BACKUP_DIR/redis-$STAMP.rdb"
UPLOADS_FILE="$BACKUP_DIR/uploads-$STAMP.tar.gz"
CHECKSUM_FILE="$BACKUP_DIR/sha256-$STAMP.txt"
TMP_DIR=""

cleanup() {
  if [ -n "$TMP_DIR" ] && [ -d "$TMP_DIR" ]; then
    rm -rf "$TMP_DIR"
  fi
}
trap cleanup EXIT INT TERM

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

if [ "$BACKUP_UPLOADS" = "true" ]; then
  if command -v docker >/dev/null 2>&1; then
    TMP_DIR="$(mktemp -d)"
    mkdir -p "$TMP_DIR/uploads"
    if docker cp "$UPLOADS_CONTAINER:$UPLOADS_PATH/." "$TMP_DIR/uploads" 2>/dev/null; then
      tar -czf "$UPLOADS_FILE" -C "$TMP_DIR" uploads
    else
      echo "warning: uploads backup skipped ($UPLOADS_CONTAINER:$UPLOADS_PATH unavailable)" >&2
    fi
  else
    echo "warning: docker not found, skip uploads backup" >&2
  fi
fi

if command -v sha256sum >/dev/null 2>&1; then
  (
    cd "$BACKUP_DIR"
    # shellcheck disable=SC2086
    sha256sum $(ls -1 \
      "shiye-db-$STAMP.sql" \
      "redis-$STAMP.rdb" \
      "uploads-$STAMP.tar.gz" 2>/dev/null) > "sha256-$STAMP.txt" || true
  )
fi

find "$BACKUP_DIR" -type f -mtime +"$KEEP_DAYS" -delete

if [ "${OFFSITE_BACKUP_ENABLED:-false}" = "true" ]; then
  if ! sh "$(dirname "$0")/backup-offsite.sh" "$STAMP" "$BACKUP_DIR"; then
    echo "warning: offsite backup failed for $STAMP" >&2
    if [ "${OFFSITE_REQUIRED:-false}" = "true" ]; then
      exit 1
    fi
  fi
fi

echo "backup completed:"
echo "  $DB_FILE"
echo "  $REDIS_FILE"
if [ -f "$UPLOADS_FILE" ]; then
  echo "  $UPLOADS_FILE"
fi
if [ -f "$CHECKSUM_FILE" ]; then
  echo "  $CHECKSUM_FILE"
fi
