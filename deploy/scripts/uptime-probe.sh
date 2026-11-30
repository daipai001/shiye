#!/usr/bin/env bash
# 外部拨测：在 GitHub Actions runner 上检查 HTTPS 站点和证书，不依赖生产服务器。
set -uo pipefail

DOMAIN="${DOMAIN:-shiye.myhyw.asia}"
ADMIN_DOMAIN="${ADMIN_DOMAIN:-admin.myhyw.asia}"
PANEL_DOMAIN="${PANEL_DOMAIN:-panel.myhyw.asia}"
OPS_ALERT_WEBHOOK_TYPE="${OPS_ALERT_WEBHOOK_TYPE:-feishu}"
BROWSER_UA="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
failures=()

check() {
  local name="$1" url="$2" ua="${3:-}"
  local args=(-sS -o /dev/null -w '%{http_code}' --max-time 15)
  if [ -n "$ua" ]; then
    args+=(-A "$ua")
  fi
  local code
  code=$(curl "${args[@]}" "$url" 2>/dev/null || true)
  if [ "$code" != "200" ] && [ "$code" != "301" ] && [ "$code" != "302" ]; then
    failures+=("$name HTTP $code ($url)")
  fi
}

check_cert() {
  local domain="$1"
  local result
  result=$(timeout 15 openssl s_client -servername "$domain" -connect "$domain:443" </dev/null 2>/dev/null \
    | openssl x509 -noout -checkend $((14 * 86400)) 2>/dev/null || true)
  if [ -z "$result" ] || echo "$result" | grep -qi 'will expire'; then
    failures+=("证书即将过期或无法检查：$domain")
  fi
}

check "用户端健康检查" "https://$DOMAIN/api/v1/health"
check "用户端首页" "https://$DOMAIN/"
check "管理端" "https://$ADMIN_DOMAIN/"
check "宝塔面板" "https://$PANEL_DOMAIN/login" "$BROWSER_UA"
check_cert "$DOMAIN"
check_cert "$ADMIN_DOMAIN"
check_cert "$PANEL_DOMAIN"

if [ "${#failures[@]}" -eq 0 ]; then
  echo "uptime probe passed"
  exit 0
fi

message="[拾页外部拨测] $(date -u '+%Y-%m-%dT%H:%M:%SZ')"
for failure in "${failures[@]}"; do
  message="$message
- $failure"
done
echo "$message" >&2

if [ -z "${OPS_ALERT_WEBHOOK_URL:-}" ]; then
  echo "OPS_ALERT_WEBHOOK_URL not configured" >&2
  exit 1
fi

escaped=$(printf '%s' "$message" | sed 's/\\/\\\\/g; s/"/\\"/g' | awk '{printf "%s\\n", $0}')
case "$OPS_ALERT_WEBHOOK_TYPE" in
  wecom) payload="{\"msgtype\":\"text\",\"text\":{\"content\":\"$escaped\"}}" ;;
  generic) payload="{\"text\":\"$escaped\"}" ;;
  *) payload="{\"msg_type\":\"text\",\"content\":{\"text\":\"$escaped\"}}" ;;
esac
curl -fsS --max-time 15 -X POST -H 'Content-Type: application/json' \
  --data "$payload" "$OPS_ALERT_WEBHOOK_URL" >/dev/null || true
exit 1
