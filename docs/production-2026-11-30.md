# 2026-11-30 生产部署记录（myhyw.asia）

## 访问地址

- 用户端：https://shiye.myhyw.asia
- 管理端：https://admin.myhyw.asia
- 健康检查：https://shiye.myhyw.asia/api/v1/health

服务器：阿里云 2C4G / 40GB，公网 `8.163.136.113`，已有 `offerdesk` 项目保持不动。

## 部署形态

- 独立 Compose 项目 `shiye`，容器 `shiye-*`，网络 `shiye_default`，卷 `shiye_*`。
- 端口只绑 `127.0.0.1`：web 25173/25174，API 28080/28081，MySQL 23306，Redis 26379。
- 宝塔 Nginx 新增两个站点反代到 25173/25174；没有启动 Caddy，未占用 80/443。
- SSL：`acme.sh` 申请 Let's Encrypt，证书在 `/www/server/panel/vhost/cert/{shiye,admin}.myhyw.asia/`，已安装续期 reload 钩子。
- Nginx 模板：`deploy/nginx/shiye.myhyw.asia.conf`、`deploy/nginx/admin.myhyw.asia.conf`。
- 容器 `restart: unless-stopped`。
- 数据库迁移全部执行并记录在 `schema_migrations`。

## 配置

- 生产环境文件：`/opt/shiye/deploy/.env.production`（600，未提交仓库）。
- AI：DeepSeek + SiliconFlow，真实调用已验证。
- `VECTOR_STORE=hash`（4GB 服务器暂不启用 HNSW）。
- `MAIL_ENABLED=false`；忘记密码/重发验证返回 `50303`。
- 管理员初始密码已重置，密码保存在服务器 `/root/shiye-admin-password.txt`（600）。

## 验证结果

- 用户注册 → 上传 Markdown → 真实 AI 问答：3 条引用，`done`，无 error；usage 2519 tokens / ¥0.003452。
- 管理端 API 登录：200。
- HTTPS：用户端/管理端 200，HTTP 301 到 HTTPS。
- 宝塔外部 8888 面板：面板进程正常，但外网请求被面板安全策略返回 404；localhost 访问正常。可加 `panel.myhyw.asia` 反代到 `127.0.0.1:8888`，或使用 SSH 隧道。
- OCR：本地 OCR 镜像用 3 份真实 PDF 验证通过（见 `docs/ocr-test-2026-11-30.md`）；生产镜像默认未启用 OCR。
- 备份：`/opt/shiye/backups`，每日 04:15 通过 `/etc/cron.d/shiye-backup` 执行。

## 仍需处理

1. SMTP 账号/域名/SPF/DKIM；启用前注册可正常使用，但无法自助找回密码。
2. 如需直接访问宝塔面板：添加 `panel.myhyw.asia` A 记录后配置反代，或使用 SSH 隧道。
3. 生产 OCR：设置 `INSTALL_OCR=true` 重新构建 user-api 镜像，并设置 `OCR_ENABLED=true`。
4. 真实用户资料/问答集评测，以及真实 DeepSeek/BGE 压测。
5. 数据量超过 3～5 万切片后再评估 HNSW；4GB 服务器不建议百万级。
