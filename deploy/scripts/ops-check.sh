#!/usr/bin/env bash
# 拾页生产巡检：站点、磁盘、内存、容器、备份新鲜度、证书有效期。
# 用法：shiye-ops-check [--dry-run|--test]
set -uo pipefail

ROOT_DIR="${SHIYE_ROOT:-/opt/shiye}"
ENV_FILE="$ROOT_DIR/deploy/.env.production"
BACKUP_DIR="${BACKUP_DIR:-$ROOT_DIR/backups}"
STATE_FILE="${STATE_FILE:-/var/lib/shiye/ops-alert.state}"
SUPPRESS_SECONDS="${SUPPRESS_SECONDS:-21600}"
DISK_THRESHOLD="${DISK_THRESHOLD:-80}"
MEMORY_MIN_MB="${MEMORY_MIN_MB:-150}"
BACKUP_MAX_AGE_HOURS="${BACKUP_MAX_AGE_HOURS:-26}"
BROWSER_UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

preset_webhook="${OPS_ALERT_WEBHOOK_URL:-}"
preset_webhook_type="${OPS_ALERT_WEBHOOK_TYPE:-}"
if [ -f "$ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  . "$ENV_FILE"
  set +a
fi
if [ -n "$preset_webhook" ]; then
  OPS_ALERT_WEBHOOK_URL="$preset_webhook"
fi
if [ -n "$preset_webhook_type" ]; then
  OPS_ALERT_WEBHOOK_TYPE="$preset_webhook_type"
fi
DOMAIN="${DOMAIN:-shiye.myhyw.asia}"
ADMIN_DOMAIN="${ADMIN_DOMAIN:-admin.myhyw.asia}"
PANEL_DOMAIN="${PANEL_DOMAIN:-panel.myhyw.asia}"
OPS_ALERT_WEBHOOK_TYPE="${OPS_ALERT_WEBHOOK_TYPE:-feishu}"

MODE="${1:-run}"
failures=()

add_failure() {
  failures+=("$1")
}

check_http() {
  local name="$1" url="$2" ua="${3:-}"
  local args=(-sS -o /dev/null -w '%{http_code}' --max-time 10)
  if [ -n "$ua" ]; then
    args+=(-A "$ua")
  fi
  local code
  code=$(curl "${args[@]}" "$url" 2>/dev/null || true)
  if [ "$code" != "200" ] && [ "$code" != "301" ] && [ "$code" != "302" ]; then
    add_failure "$name HTTP $code ($url)"
  fi
}

check_container() {
  local name="$1"
  local status health
  status=$(docker inspect -f '{{.State.Status}}' "$name" 2>/dev/null || echo missing)
  if [ "$status" != "running" ]; then
    add_failure "容器 $name 状态=$status"
    return
  fi
  health=$(docker inspect -f '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$name" 2>/dev/null || true)
  if [ -n "$health" ] && [ "$health" != "healthy" ]; then
    add_failure "容器 $name 健康=$health"
  fi
}

check_backup_age() {
  local pattern="$1" label="$2"
  local newest epoch now age
  newest=$(find "$BACKUP_DIR" -maxdepth 1 -type f -name "$pattern" -printf '%T@ %p\n' 2>/dev/null \
    | sort -nr | head -n 1 | awk '{print $1}')
  if [ -z "$newest" ]; then
    add_failure "备份缺失：$label"
    return
  fi
  now=$(date +%s)
  age=$(( (now - ${newest%.*}) / 3600 ))
  if [ "$age" -gt "$BACKUP_MAX_AGE_HOURS" ]; then
    add_failure "备份过期：$label ${age}h"
  fi
}

check_cert() {
  local domain="$1"
  if ! command -v openssl >/dev/null 2>&1; then
    return
  fi
  local result
  result=$(timeout 12 openssl s_client -servername "$domain" -connect "$domain:443" </dev/null 2>/dev/null \
    | openssl x509 -noout -checkend $((14 * 86400)) 2>/dev/null || true)
  if [ -z "$result" ] || echo "$result" | grep -qi 'will expire'; then
    add_failure "证书即将过期或无法检查：$domain"
  fi
}

json_escape() {
  printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | awk '{printf "%s\\n", $0}'
}

send_alert() {
  local message="$1"
  if [ -z "${OPS_ALERT_WEBHOOK_URL:-}" ]; then
    echo "[ops] OPS_ALERT_WEBHOOK_URL 未配置，无法发送通知：" >&2
    echo "$message" >&2
    return 1
  fi
  local escaped payload
  escaped=$(json_escape "$message")
  case "$OPS_ALERT_WEBHOOK_TYPE" in
    wecom)
      payload="{\"msgtype\":\"text\",\"text\":{\"content\":\"$escaped\"}}"
      ;;
    generic)
      payload="{\"text\":\"$escaped\"}"
      ;;
    *)
      payload="{\"msg_type\":\"text\",\"content\":{\"text\":\"$escaped\"}}"
      ;;
  esac
  curl -fsS --max-time 10 -X POST \
    -H 'Content-Type: application/json' \
    --data "$payload" "$OPS_ALERT_WEBHOOK_URL" >/dev/null
}

if [ "$MODE" = "--test" ]; then
  if send_alert "[拾页] 告警测试 $(hostname) $(date -u '+%Y-%m-%dT%H:%M:%SZ')"; then
    echo "test alert sent"
    exit 0
  fi
  exit 1
fi

check_http "用户端健康检查" "https://$DOMAIN/api/v1/health"
check_http "管理端" "https://$ADMIN_DOMAIN/"
check_http "宝塔面板" "https://$PANEL_DOMAIN/login" "$BROWSER_UA"

for container in shiye-mysql shiye-redis shiye-user-api shiye-admin-api shiye-user-web shiye-admin-web; do
  check_container "$container"
done

disk=$(df -P / | awk 'NR==2 {gsub(/%/,"",$5); print $5}')
if [ -n "$disk" ] && [ "$disk" -ge "$DISK_THRESHOLD" ]; then
  add_failure "磁盘使用率 ${disk}%"
fi

mem_available=$(free -m 2>/dev/null | awk '/^Mem:/{print $7}')
if [ -n "$mem_available" ] && [ "$mem_available" -lt "$MEMORY_MIN_MB" ]; then
  add_failure "可用内存仅 ${mem_available}MB"
fi

check_backup_age 'shiye-db-*.sql' 'MySQL'
check_backup_age 'uploads-*.tar.gz' 'uploads'

check_cert "$DOMAIN"
check_cert "$ADMIN_DOMAIN"
check_cert "$PANEL_DOMAIN"

if [ "${#failures[@]}" -eq 0 ]; then
  if [ -f "$STATE_FILE" ]; then
    send_alert "[拾页] 已恢复：$(hostname) $(date -u '+%Y-%m-%dT%H:%M:%SZ')" || true
    rm -f "$STATE_FILE"
  fi
  if [ "$MODE" = "--dry-run" ]; then
    echo "all checks passed"
  fi
  exit 0
fi

message="[拾页] 告警：$(hostname) $(date -u '+%Y-%m-%dT%H:%M:%SZ')"
for failure in "${failures[@]}"; do
  message="$message
- $failure"
done

if [ "$MODE" = "--dry-run" ]; then
  echo "$message"
  exit 1
fi

hash=$(printf '%s\n' "${failures[@]}" | sha256sum | awk '{print $1}')
now=$(date +%s)
if [ -f "$STATE_FILE" ]; then
  last_hash=$(cut -d'|' -f1 "$STATE_FILE" 2>/dev/null || true)
  last_time=$(cut -d'|' -f2 "$STATE_FILE" 2>/dev/null || echo 0)
  if [ "$last_hash" = "$hash" ] && [ $((now - last_time)) -lt "$SUPPRESS_SECONDS" ]; then
    echo "[ops] same failure within suppression window, skip notification" >&2
    exit 1
  fi
fi

mkdir -p "$(dirname "$STATE_FILE")"
if send_alert "$message"; then
  printf '%s|%s\n' "$hash" "$now" > "$STATE_FILE"
  echo "[ops] alert sent: ${#failures[@]} issue(s)" >&2
else
  echo "[ops] alert send failed" >&2
fi
exit 1
