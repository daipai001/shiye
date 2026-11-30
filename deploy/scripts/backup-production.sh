#!/usr/bin/env bash
# 生产备份包装：读取 /opt/shiye/deploy/.env.production，备份 MySQL + Redis。
set -euo pipefail

ROOT_DIR="${SHIYE_ROOT:-/opt/shiye}"
ENV_FILE="$ROOT_DIR/deploy/.env.production"
cd "$ROOT_DIR"
set -a
# shellcheck disable=SC1090
. "$ENV_FILE"
set +a

# MYSQL_PORT/REDIS_PORT 形如 127.0.0.1:23306
DB_HOST="${MYSQL_PORT%%:*}"
DB_PORT="${MYSQL_PORT##*:}"
if [ "$DB_HOST" = "$DB_PORT" ]; then DB_HOST=127.0.0.1; fi
REDIS_BIND_HOST="${REDIS_PORT%%:*}"
REDIS_BIND_PORT="${REDIS_PORT##*:}"
if [ "$REDIS_BIND_HOST" = "$REDIS_BIND_PORT" ]; then REDIS_BIND_HOST=127.0.0.1; fi

DB_HOST="$DB_HOST" DB_PORT="$DB_PORT" DB_NAME=shiye DB_USERNAME=root \
DB_PASSWORD="$DB_PASSWORD" \
REDIS_HOST="$REDIS_BIND_HOST" REDIS_PORT="$REDIS_BIND_PORT" \
REDIS_CONTAINER=shiye-redis \
UPLOADS_CONTAINER=shiye-user-api UPLOADS_PATH=/app/data/uploads \
BACKUP_UPLOADS="${BACKUP_UPLOADS:-true}" \
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/backups}" KEEP_DAYS="${KEEP_DAYS:-14}" \
bash "$ROOT_DIR/deploy/scripts/backup.sh"
