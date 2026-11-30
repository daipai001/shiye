#!/usr/bin/env sh
# 把某一次备份复制到异地：OSS、rclone 或自定义命令三选一。
set -eu

STAMP="${1:?backup stamp required}"
BACKUP_DIR="${2:?backup dir required}"

if [ -n "${OFFSITE_BACKUP_CMD:-}" ]; then
  BACKUP_DIR="$BACKUP_DIR" STAMP="$STAMP" sh -c "$OFFSITE_BACKUP_CMD"
  exit 0
fi

if [ -n "${RCLONE_REMOTE:-}" ]; then
  if ! command -v rclone >/dev/null 2>&1; then
    echo "rclone not found" >&2
    exit 1
  fi
  for file in "shiye-db-$STAMP.sql" "redis-$STAMP.rdb" "uploads-$STAMP.tar.gz" "sha256-$STAMP.txt"; do
    if [ -f "$BACKUP_DIR/$file" ]; then
      rclone copyto "$BACKUP_DIR/$file" "$RCLONE_REMOTE/$file"
    fi
  done
  echo "offsite backup completed via rclone: $RCLONE_REMOTE"
  exit 0
fi

if [ -n "${OSS_BUCKET:-}" ]; then
  if ! command -v ossutil >/dev/null 2>&1; then
    echo "ossutil not found; install it or set OFFSITE_BACKUP_CMD/RCLONE_REMOTE" >&2
    exit 1
  fi
  prefix="${OSS_PREFIX:-shiye}"
  for file in "shiye-db-$STAMP.sql" "redis-$STAMP.rdb" "uploads-$STAMP.tar.gz" "sha256-$STAMP.txt"; do
    if [ -f "$BACKUP_DIR/$file" ]; then
      # shellcheck disable=SC2086
      ossutil cp -f "$BACKUP_DIR/$file" "oss://$OSS_BUCKET/$prefix/$file" $OSSUTIL_ARGS
    fi
  done
  echo "offsite backup completed via OSS: oss://$OSS_BUCKET/$prefix/"
  exit 0
fi

echo "offsite backup skipped: set OFFSITE_BACKUP_CMD, RCLONE_REMOTE or OSS_BUCKET" >&2
exit 1
