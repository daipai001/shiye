# 生产加固记录（2026-12-01）

> 覆盖：备份、恢复演练、监控告警、发布链路、日志轮转、JVM 上限、邀请制、账号注销/数据导出。
> 生产：`https://shiye.myhyw.asia`、`https://admin.myhyw.asia`、`https://panel.myhyw.asia`。

## 1. 邀请制

生产已改为邀请制：

```dotenv
REGISTRATION_ENABLED=true
REGISTRATION_INVITATION_REQUIRED=true
REGISTRATION_INVITATION_CODE=<随机邀请码>
```

- 邀请码保存在服务器 `/root/shiye-invite-code.txt`（600），也写入 `/opt/shiye/deploy/.env.production`。
- 注册页需要填写 `invitationCode`；不填返回 `40301 邀请码无效`。
- 邀请码可随时在 `.env.production` 修改并重建 user-api，或等 SMTP/邮箱验证/验证码齐备后关闭邀请制。

## 2. 备份补齐

`deploy/scripts/backup.sh` 现在备份：

| 文件 | 内容 |
|---|---|
| `shiye-db-<stamp>.sql` | MySQL（`--single-transaction`） |
| `redis-<stamp>.rdb` | Redis RDB |
| `uploads-<stamp>.tar.gz` | `shiye-uploads` 卷（PDF/Markdown/TXT 原文件） |
| `sha256-<stamp>.txt` | 上述文件 SHA-256 |

- 生产包装：`/usr/local/bin/shiye-backup` → `deploy/scripts/backup-production.sh`。
- 保留：`KEEP_DAYS=14`。
- 定时：`/etc/cron.d/shiye-backup` 每天 04:15。
- 部署前：`deploy-production.sh` 也会调用同一备份脚本。

### 异地副本（需要你提供目标）

支持三种方式，配置在 `/opt/shiye/deploy/.env.production`：

```dotenv
# A. 阿里云 OSS（推荐）
OFFSITE_BACKUP_ENABLED=true
OSS_BUCKET=your-bucket
OSS_PREFIX=shiye
# ossutil 已配置好凭证，或用 OSSUTIL_ARGS 传 -e/-i/-k

# B. rclone
OFFSITE_BACKUP_ENABLED=true
RCLONE_REMOTE=remote:shiye-backups

# C. 任意命令
OFFSITE_BACKUP_ENABLED=true
OFFSITE_BACKUP_CMD='rsync -az "$BACKUP_DIR"/ *"$STAMP"* backup@host:/srv/shiye/'
```

- `OFFSITE_REQUIRED=true` 时异地失败会让备份脚本返回非 0；默认只告警不阻断。
- 当前生产未配置 OSS/rclone，因此**异地副本尚未生效**；本地备份 + 校验已生效。

### 恢复演练

```bash
sudo /usr/local/bin/shiye-restore-verify            # 最近一次
sudo /usr/local/bin/shiye-restore-verify 20261130-160531
```

脚本会：

1. 用 `sha256sum -c` 校验备份文件；
2. 导入临时库 `shiye_restore_verify_*`，对比 `users/articles/article_chunks/conversations/messages/citations/ai_usage` 行数；
3. 解压 uploads 包并对比文件数和大小；
4. 用 `redis-check-rdb` 校验 RDB；
5. 删除临时库和临时目录。

2026-11-30 已用非空数据完成一次演练：1 用户、1 资料、6 切片、3 条 AI 用量、1 个上传文件，全部一致，RDB `Checksum OK`。

## 3. 监控告警

### 3.1 服务器本地巡检

`/usr/local/bin/shiye-ops-check`（`deploy/scripts/ops-check.sh`），cron 每 5 分钟：

- 用户端健康检查、管理端、宝塔面板 HTTPS；
- MySQL/Redis/两个 API/两个 Web 容器状态和健康；
- 根分区使用率 ≥80%；
- 可用内存 <150MB；
- MySQL 备份和 uploads 备份超过 26 小时；
- 三个域名证书剩余 <14 天。

告警发到飞书/企微群机器人：

```dotenv
OPS_ALERT_WEBHOOK_TYPE=feishu   # feishu / wecom / generic
OPS_ALERT_WEBHOOK_URL=https://open.feishu.cn/open-apis/bot/v2/hook/...
```

- 同一组故障 6 小时内只发一次；恢复后发一条“已恢复”。
- 未配置 Webhook 时只写 `/var/log/shiye-ops.log`，不会静默假装成功。

测试：

```bash
sudo /usr/local/bin/shiye-ops-check --dry-run
sudo /usr/local/bin/shiye-ops-check --test
```

### 3.2 外部拨测

`.github/workflows/uptime.yml` 每 10 分钟从 GitHub Actions runner 检查：

- `https://shiye.myhyw.asia/api/v1/health`
- 用户端首页、管理端、宝塔面板
- 三个域名证书

失败时向 `OPS_ALERT_WEBHOOK_URL` 发消息；未配置时工作流失败，GitHub 会通知仓库负责人。
需要配置仓库 secret：`OPS_ALERT_WEBHOOK_URL`；可选变量 `OPS_ALERT_WEBHOOK_TYPE=feishu`。

> GitHub 定时任务可能延迟几分钟；对 5 分钟级 SLA，建议同时用阿里云云监控。

### 3.3 阿里云云监控

服务器已安装并运行 `cloudmonitor-agent`（`/usr/local/cloudmonitor`，`cloudmonitor.service`）。在阿里云控制台：

1. 云监控 → 主机监控 → 确认实例 `i-7xv8da3ydcpev4bqepvf` 在线。
2. 创建报警规则：
   - CPU > 80% 持续 5 分钟；
   - 内存使用率 > 85% 持续 5 分钟；
   - 磁盘使用率 > 80%；
   - 实例状态 = 非运行。
3. 通知方式选短信/邮件/钉钉/飞书 Webhook（按控制台支持的类型）。
4. 建议同时给 `shiye.myhyw.asia` 配“站点监控/拨测”，周期 1～5 分钟。

## 4. 发布链路

### 4.1 版本 tag

- 生产 `.env.production` 使用固定版本：`IMAGE_TAG=v0.47.0`，不再用浮动 `latest`。
- 回滚时把 `IMAGE_TAG` 改回上一版本并重建即可。
- 当前 `PULL_IMAGES=false`：GHCR 从服务器拉取不稳定，镜像由本地构建后上传/加载。

### 4.2 阿里云 ACR（推荐，需要账号信息）

CD 已支持可选 ACR 镜像：

- 仓库变量：`ACR_REGISTRY`（如 `registry.cn-guangzhou.aliyuncs.com`）、`ACR_NAMESPACE`；
- 仓库 secrets：`ACR_USERNAME`、`ACR_PASSWORD`；
- 设置后，CD 在推送 GHCR 的同时推送同名 ACR 镜像。

生产切换：

```dotenv
IMAGE_PREFIX=registry.cn-guangzhou.aliyuncs.com/<namespace>
IMAGE_TAG=v0.47.0
PULL_IMAGES=true
```

然后在服务器执行 `docker login <ACR>`，之后 `deploy-production.sh` 可恢复一键拉起。
需要你提供 ACR 地域、命名空间和 RAM 用户（push/pull 权限）。

### 4.3 当前手工发布

1. 本地 `mvn package`、`npm run build`；
2. `docker build` 生成 `vX.Y.Z` 镜像；
3. `docker save` → `scp` → 服务器 `docker load`；
4. 更新 `.env.production` 的 `IMAGE_TAG`，`docker compose up -d`。

## 5. 日志与 JVM

- 所有核心容器使用 `json-file`，`max-size=10m`、`max-file=3`，单容器最多约 30MB。
- API 容器加 `JAVA_TOOL_OPTIONS`：`-Xms128m -Xmx512m -XX:MaxMetaspaceSize=256m`，避免 4GB 机器被两个 Java 服务吃满。
- 可在 `.env.production` 用 `USER_API_JAVA_OPTS` / `ADMIN_API_JAVA_OPTS` 覆盖。
- 当前内存约 2.6G / 3.5G，余量约 900MB；放量前建议升 8GB。

## 6. 账号注销与数据导出

- 用户端“设置 → 数据与账号”：
  - **导出 ZIP**：账户资料、资料正文、会话/引用、团队身份、文件元数据、用量 CSV；
  - **注销账号**：输入密码确认，删除个人资料、切片、向量、上传文件、书签、会话、用量、插件偏好、团队关系和邀请。
- 团队 OWNER 必须先转让或解散团队，否则返回 `40901`。
- 保留：全站/团队聚合用量、管理员审计（180 天）、备份（14 天）。
- API：`GET /api/v1/account/export`、`POST /api/v1/account/delete`。
- 文档：`docs/api.md`、`docs/schema.md`；隐私政策和条款：`/privacy`、`/terms`。

## 7. 仍需你提供

1. `OPS_ALERT_WEBHOOK_URL`（飞书/企微机器人）。
2. 阿里云 OSS bucket/凭证，或另一台机器 + rclone/rsync。
3. 阿里云 ACR 地域/命名空间/RAM 用户（可选但推荐）。
4. SMTP 信息（见 `docs/smtp-setup.md`）。
