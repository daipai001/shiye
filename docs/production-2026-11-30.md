# 2026-11-30 生产部署记录（myhyw.asia）

## 访问地址

- 用户端：https://shiye.myhyw.asia
- 管理端：https://admin.myhyw.asia
- 宝塔面板：https://panel.myhyw.asia/login
- 健康检查：https://shiye.myhyw.asia/api/v1/health

服务器：阿里云 2C4G / 40GB，公网 `8.163.136.113`，已有 `offerdesk` 项目保持不动。

## 部署形态

- 独立 Compose 项目 `shiye`，容器 `shiye-*`，网络 `shiye_default`，卷 `shiye_*`。
- 端口只绑 `127.0.0.1`：web 25173/25174，API 28080/28081，MySQL 23306，Redis 26379。
- 宝塔 Nginx 新增三个站点：用户端/管理端反代到 25173/25174，面板反代到 127.0.0.1:8888；没有启动 Caddy，未占用 80/443。
- SSL：`acme.sh` 申请 Let's Encrypt，证书在 `/www/server/panel/vhost/cert/{shiye,admin,panel}.myhyw.asia/`，已安装续期 reload 钩子。
- Nginx 模板：`deploy/nginx/shiye.myhyw.asia.conf`、`deploy/nginx/admin.myhyw.asia.conf`、`deploy/nginx/panel.myhyw.asia.conf`。
- 生产 `PULL_IMAGES=false`、`IMAGE_TAG=v0.47.0`：GHCR 拉取不稳定，当前镜像由本地构建后上传/加载；服务器上保留 `/opt/shiye/images` 离线镜像包。
- 容器 `restart: unless-stopped`；核心容器 `json-file` 日志 10MB × 3 轮转；API 设置 `-Xmx512m` 上限。
- 数据库迁移全部执行并记录在 `schema_migrations`。
- 注册当前为邀请制：`REGISTRATION_INVITATION_REQUIRED=true`，邀请码在 `/root/shiye-invite-code.txt`（600）。

## 配置

- 生产环境文件：`/opt/shiye/deploy/.env.production`（600，未提交仓库）。
- AI：DeepSeek + SiliconFlow，真实调用已验证。
- `VECTOR_STORE=hash`（4GB 服务器暂不启用 HNSW）。
- `MAIL_ENABLED=true`：阿里云 DirectMail，发信地址 `noreply@myhyw.asia`；SMTP 465 SSL 已验证，应用已向 `1360555405@qq.com` 发出验证邮件并被用户确认收到/验证。SPF 已改为 `v=spf1 include:spf1.dm.aliyun.com -all`，回信地址已验证通过。SMTP 发送失败现在抛 `MailDeliveryException`，忘记密码/重发验证不再静默成功。
- `OCR_ENABLED=true`，生产 user-api 镜像已安装 Tesseract 5.5 + `chi_sim`/`eng`；`OCR_MAX_PAGES=20`、`OCR_DPI=200`、`OCR_MIN_TEXT_CHARS=80`。
- 管理员初始密码已重置，密码保存在服务器 `/root/shiye-admin-password.txt`（600）。
- 宝塔面板密码已重置并开启 2FA；密码、TOTP 密钥和二维码在服务器 `/home/admin/bt-panel-password.txt`、`bt-panel-2fa.txt`、`bt-panel-2fa.png`（600）。登录后请保存到密码管理器并删除服务器明文。
- 测试账号 `1360555405@qq.com` 密码已重置，显示名改为“拾页用户”；新密码在 `/home/admin/shiye-test-account-password.txt`（600）。
- 账号注销与数据导出已上线；导出同一用户每分钟最多 1 次，超过 5000 篇或 2000 万正文字符返回 `40901`。隐私政策/服务条款：`/privacy`、`/terms`。
- 系统设置表为空，运行参数来自 `.env.production`。

## 验证结果

- 用户注册 → 上传 Markdown → 真实 AI 问答：3 条引用，`done`，无 error；usage 2519 tokens / ¥0.003452。
- 管理端 API 登录：200。
- 真实客户端 IP：修复 `TRUSTED_PROXIES` 未传入容器的问题后，外网注册在 `refresh_tokens.ip` 记录为客户端公网 IP（`183.6.68.81`），不再记录 Docker 网关地址。
- HTTPS：用户端/管理端/面板 200，HTTP 301 到 HTTPS。
- 宝塔面板：`https://panel.myhyw.asia/login` 已通过 Nginx 反代到 `127.0.0.1:8888`，浏览器可正常打开（面板会拦截 curl 的 User-Agent，浏览器不受影响）。
- OCR：本地 OCR 镜像用 3 份真实 PDF 验证通过（见 `docs/ocr-test-2026-11-30.md`）；生产已启用，并用“27 届各学院拍摄时间表”验证：12.1s、READY、3181 字符。
- 备份：`/opt/shiye/backups`，每日 04:15；包含 MySQL、Redis、uploads 卷和 SHA-256；已完成非空恢复演练（1 用户/1 资料/6 切片/3 条用量/1 个上传文件，行数与文件一致），并在清空测试数据后再次演练通过。
- 真实 RAG 评测：10 份项目文档 / 18 条真实问题 / 真实 DeepSeek + BGE-M3；recall@5 1.0、答案正确率 0.9861、严格引用准确率 0.4907、平均 2712ms、总成本 ¥0.099686（见 `docs/rag-eval-2026-12-01-real-docs.md`）。
- 真实并发基线：3 并发 / 10 请求，10/10 成功，P50 1889ms、P95 2797ms，103,092 tokens / ¥0.070468。
- 账号注销：邀请码注册 → 上传 → 导出 ZIP → 注销；`users/articles/chunks/files/refresh_tokens` 和 Redis 用户键、uploads 文件均清零；团队 OWNER 注销返回 `40901`，解散团队后可注销。注销后会二次清理并 `BGSAVE` 向量库，重启 Redis 后残留键仍为 0。
- 前端 UI：Playwright 在生产验证 `/privacy`、`/terms`、邀请码输入、设置页“导出 ZIP”下载和“注销账号”弹窗，全部通过。
- 监控：`shiye-ops-check` 每 5 分钟巡检，`--dry-run` 通过；GitHub Actions `uptime.yml` 外部拨测；云监控 agent 运行中。
- 邮箱：`MAIL_ENABLED=false`，未配置 SMTP；相关接口返回 `50303` 或跳过发送。

## 仍需处理

1. SMTP 已发通，SPF 已修正，回信地址已验证；观察 QQ/其他邮箱的垃圾箱与 `Authentication-Results`。
2. `OPS_ALERT_WEBHOOK_URL`（飞书/企微）和异地备份（OSS/rclone）；见 `docs/ops-hardening-2026-12-01.md`。
3. 阿里云 ACR（可选）恢复一键发布；当前用固定版本 tag + 手工加载镜像。
4. 真实用户资料/问答集评测，以及真实 DeepSeek/BGE 压测。
5. 数据量超过 3～5 万切片后再评估 HNSW；4GB 服务器不建议百万级。
6. 确认 `myhyw.asia` ICP 备案覆盖子域名，并在页脚放备案号。
