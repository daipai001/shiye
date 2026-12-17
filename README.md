# 拾页（ShiYe）

[![CI](https://github.com/daipai001/shiye/actions/workflows/ci.yml/badge.svg)](https://github.com/daipai001/shiye/actions/workflows/ci.yml)
[![CD](https://github.com/daipai001/shiye/actions/workflows/cd.yml/badge.svg)](https://github.com/daipai001/shiye/actions/workflows/cd.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

> Turn browser bookmarks into a searchable, citation-backed AI knowledge base.

**Live:** https://shiye.myhyw.asia · **Admin:** https://admin.myhyw.asia

## Architecture

```mermaid
flowchart LR
  WEB[Vue 3 User Web] --> EDGE[Nginx / Caddy TLS]
  EXT[WXT Browser Extension] --> EDGE
  ADMIN[Vue 3 Admin Web] --> EDGE
  EDGE --> UAPI[Spring Boot user-api]
  EDGE --> AAPI[Spring Boot admin-api]
  UAPI --> MYSQL[(MySQL 8)]
  AAPI --> MYSQL
  UAPI --> REDIS[(Redis Stack)]
  AAPI --> REDIS
  UAPI --> AI[DeepSeek / BGE-M3 / Rerank]
  UAPI --> STORAGE[(Uploads)]
  UAPI -. SSE .-> WEB
  UAPI -. SSE .-> EXT
```

![ShiYe architecture](docs/showcase/assets/shiye-architecture.png)

<sub>PNG fallback for platforms that do not render Mermaid. Vector source: [`shiye-architecture.svg`](docs/showcase/assets/shiye-architecture.svg).</sub>

## English overview

ShiYe is a self-hosted AI knowledge base built from browser bookmarks. It captures or imports pages, extracts and chunks content, builds embeddings, and answers questions with inline citations. A browser extension adds a floating assistant on any page; teams, quotas, usage accounting, and an admin console make it operable beyond a demo.

- **Front ends:** Vue 3 + TypeScript user web, WXT extension for Chrome/Edge/Firefox, Vue 3 admin console
- **Backends:** Spring Boot 3 + Java 21, `user-api` and `admin-api`
- **Retrieval:** BGE-M3 embeddings, MySQL ngram full-text, RRF fusion, optional BGE reranker
- **Streaming:** SSE events for meta / citation / delta / usage / done / error
- **Platform:** MySQL 8, Redis Stack, Docker Compose, Prometheus, Alertmanager, GitHub Actions
- **Quality:** 313 backend tests (50 API controller tests; JaCoCo instruction: common 73.1%, user-api 47.6%, admin-api 59.7%), 33 frontend tests, Playwright E2E, load tests, RAG evaluation
- **Operations:** team spaces, token/cost quotas, usage reservations, audit retention, encrypted backups

Quick start: see [`README`](README.md), [`docs/requirements.md`](docs/requirements.md), and [`deploy/README.md`](deploy/README.md). Licensed under the [MIT License](LICENSE).

---

## 中文文档

> 收藏不是终点，能问才是。

把浏览器书签文件夹变成可对话的个人知识库：任意网页点悬浮球，基于收藏内容提问，回答带原文引用，AI 用量和成本可查。

## 产品形态

- **前台 Web**：资料库、文章详情、问答、设置、用量
- **前台插件**：任意网页悬浮球、会话历史、书签文件夹导入、收藏当前页（Chrome/Edge/Firefox）
- **后台管理端**：独立 `admin-web`，用量与成本、导入/索引任务、模型与系统设置、RAG 评测、审计日志
- **前台 API**：`shiye-user-api`，Web + 插件共用
- **后台 API**：`shiye-admin-api`，管理端专用

## 技术栈

| 层 | 技术 |
|---|---|
| 前台 Web | Vue 3 + TypeScript + Vite + Pinia + Vue Router + Element Plus |
| 前台插件 | WXT 0.21 + Vue 3 + TypeScript + Shadow DOM（Chrome/Edge MV3、Firefox MV2） |
| 后台 Web | Vue 3 + TypeScript + Vite + Pinia + Vue Router + Element Plus |
| 前台 API | Spring Boot 3 + Java 21 + MyBatis + Spring AI |
| 后台 API | Spring Boot 3 + Java 21 + MyBatis |
| 数据库 | MySQL 8 |
| 向量/缓存 | Redis Stack（RediSearch） |
| 流式 | SSE（`SseEmitter`） |
| 部署 | Docker Compose + Nginx |

## 文档

- [需求文档](docs/requirements.md)
- [数据库设计](docs/schema.md)
- [接口文档](docs/api.md)
- [可点击原型](docs/prototype.html)（最新，演示用这个）
- [静态草图](docs/wireframes.html)（早期归档）

## 目录

```
shiye/
├─ frontend/
│  ├─ user-web/          # 前台 Web（Vue 3）
│  ├─ user-extension-wxt/ # 前台插件（WXT + Vue 3，当前版本）
│  ├─ user-extension/    # 前台插件 1.0.1（原生 JS，回退版本）
│  └─ admin-web/         # 后台管理端（独立 Vue 3）
├─ backend/
│  ├─ shiye-common/      # 共享基础库
│  ├─ shiye-user-api/    # 前台 API（Web + 插件共用）
│  └─ shiye-admin-api/   # 后台 API（管理端专用）
├─ docs/                 # 需求、接口、数据库设计
├─ deploy/               # Docker Compose、Nginx、SQL
└─ README.md
```

## 本地启动

### 1. 数据库

```sql
CREATE DATABASE IF NOT EXISTS shiye
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE shiye;
```

```bash
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/schema.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/seed.sql
```

已有数据库升级时，按顺序执行未执行的迁移：

```bash
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/V002__chunk_fulltext.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/V003__plugin_default_scope.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/V004__eval_answer_details.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/V005__plugin_general_mode.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/2026-11-20-team-space.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/2026-11-26-global-usage.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/2026-11-26-invite-cleanup.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/2026-11-26-eval-progress.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/2026-11-27-usage-reservations.sql
mysql -uroot -p --default-character-set=utf8mb4 shiye < deploy/sql/migrations/2026-11-27-team-audit.sql
```

- 管理员：`admin@shiye.local`
- 初始密码：见项目负责人的私密记录；首次登录后修改
- 迁移：`deploy/sql/migrations/`
- Docker 方式：`mvn -f backend/pom.xml package -DskipTests` 后 `docker compose -f deploy/docker-compose.yml up -d --build`

### 生产部署（myhyw.asia）

生产服务器已有宝塔面板和 `offerdesk` 项目，拾页使用独立 Compose 项目、`shiye-*` 容器和子域名，避免端口冲突：

```bash
cp deploy/.env.production.example deploy/.env.production
# 修改 DB_PASSWORD、JWT、AI key、SMTP、域名
bash deploy/scripts/deploy-production.sh
```

- 用户端：`https://shiye.myhyw.asia`
- 管理端：`https://admin.myhyw.asia`
- 宝塔反代、DNS、SSL、防火墙步骤见 `deploy/BT-PANEL.md`。
- 已有库升级与回滚见 `docs/migration-runbook-2026-11-27.md`。
- 本次生产部署记录见 `docs/production-2026-11-30.md`。
- 备份/恢复演练、监控告警、发布链路见 `docs/ops-hardening-2026-12-01.md`。
- SMTP（邮箱验证/找回密码/团队邀请）配置见 `docs/smtp-setup.md`。

### 2. 后端

```bash
cd backend
mvn -DskipTests package
java -jar shiye-user-api/target/shiye-user-api-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
java -jar shiye-admin-api/target/shiye-admin-api-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

- 前台 API：`http://localhost:18080/api/v1`
- 后台 API：`http://localhost:18081/admin/api/v1`
- 健康检查：
  - `http://localhost:18080/api/v1/health`
  - `http://localhost:18081/admin/api/v1/health`
- 本地配置：`backend/config/application-local.yml`（已被 `.gitignore` 忽略），包含 MySQL、Redis 和两个 JWT 密钥；不要提交真实密钥。
- 本地 MySQL/Redis 使用 3306/6379；Docker Compose 映射到 13306/16379，避免冲突。

### 3. 前端

```bash
cd frontend/user-web
npm install
npm run dev        # http://localhost:15173

cd ../admin-web
npm install
npm run dev        # http://localhost:15174
```

### 4. 浏览器插件

```bash
cd frontend/user-extension-wxt
npm install
npm run build          # Chrome / Edge
npm run build:firefox  # Firefox
```

1. Chrome/Edge 打开 `chrome://extensions`
2. 打开“开发者模式”
3. “加载已解压的扩展程序” → 选择 `frontend/user-extension-wxt/.output/chrome-mv3`
4. 任意网页右下角会出现“拾”悬浮球；插件设置页可读取书签数量
5. 在网页端「插件」页生成授权码，粘贴到插件设置页连接
6. 连接后悬浮球支持资料库问答（流式 + 引用）、当前页问答（临时上下文，不落库）、通用问答、会话历史和收藏当前页
7. 书签导入后可开启「新增/修改/删除时自动同步」；移动进所选文件夹的书签会补导入
8. Firefox：`about:debugging#/runtime/this-firefox` → 临时载入 `.output/firefox-mv2/manifest.json`

插件 API / SSE 请求统一走 background，依靠 host permission 访问 API；生产 CORS 只需 Web 域名，不需要 `chrome-extension://*` 或 `moz-extension://*`。

### 5. Docker Compose

```bash
cp deploy/.env.example deploy/.env
# 编辑 deploy/.env：DB_PASSWORD、JWT、DeepSeek / Embedding key
docker compose -f deploy/docker-compose.yml up -d --build
```

- 用户端：`http://localhost:15173`
- 管理端：`http://localhost:15174`
- 用户 API：`http://localhost:18080`
- 管理 API：`http://localhost:18081`
- MySQL：`13306`，Redis Stack：`16379`

### 6. CI / CD

- `.github/workflows/ci.yml`：push/PR 时跑后端单测、两个前端构建、WXT 插件类型检查 / Chrome / Firefox 构建与 zip 打包，并启动 MySQL/Redis 跑真实 API smoke、团队 API smoke（创建团队 → 邀请 → 共享 → 标签/文件夹 → 配额 → 解散）、MySQL 备份恢复演练和 Prometheus/Alertmanager 配置校验。
- `.github/workflows/cd.yml`：推送 `v*` tag 或手动触发，构建并推送四个镜像到 GHCR。
- 可选 SSH 部署：配置仓库变量 `ENABLE_DEPLOY=true`、`IMAGE_PREFIX=ghcr.io/<owner>`，以及 secrets `DEPLOY_HOST` / `DEPLOY_USER` / `DEPLOY_SSH_KEY` / `DEPLOY_PATH`。

## 当前状态

需求、数据库、接口、原型已定稿；Maven 多模块、两个 API、两个 Web、插件悬浮球骨架均已完成并可构建。

认证模块已打通：

- 用户注册、登录、刷新、登出；资料/密码修改；插件偏好
- 注册开关、邀请码和默认新用户配额可在管理端在线配置
- 管理员独立登录、刷新、登出
- 插件一次性授权码 → 用户 token
- 前端登录页接真实接口，access token 过期自动刷新
- 注册/登录 IP 限流（默认 10 次/分钟/IP），返回 `X-RateLimit-*` 响应头
- 用户端与管理端令牌按 audience + 独立密钥隔离
- 账号注销与数据导出：`GET /api/v1/account/export` 下载 ZIP，`POST /api/v1/account/delete` 密码确认后删除个人数据；团队 OWNER 需先转让或解散团队

书签导入 M2a 已打通：

- `bookmark_folders` / `bookmark_imports` / `bookmark_items`
- 文件夹创建/列表/设为唯一主文件夹
- 导入任务创建、分批追加、列表、详情、条目分页
- 暂停/恢复/取消/重试失败项
- URL 规范化去重（锚点、`utm_*` 等追踪参数、尾斜杠）
- `Idempotency-Key` 幂等、Redis 创建限流（5 次/分钟/用户）
- 插件设置页：授权码连接、书签树、包含子文件夹、分批导入、最近任务与失败原因
- 插件 v1.1.0（WXT + Vue 3）：完整聊天面板、会话历史/重命名/删除、反馈、停止生成、失败重试、团队范围、书签导入任务、自动同步、服务端偏好、Chrome/Edge/Firefox 构建与 zip（`docs/extension-release.md`）
- 插件 API 请求统一经 background 转发，content script 不受网页 CORS 限制；Firefox 已声明 AMO 数据收集权限
- 旧版 v1.0.1（原生 JS）保留在 `frontend/user-extension` 作为回退
- 用户端「插件」页生成授权码；资料库页显示最近导入任务

书签导入 M2b（抓取/解析/切片/向量化）已打通：

- 定时 worker 消费 `PENDING` 条目：`FETCHING → 解析 → 切片 → embedding → READY / FAILED / SKIPPED`
- Jsoup 正文提取、标题/摘要/语言/字数、段落/句子边界切片（500~800 字，约 100 字重叠）
- `charStart/charEnd` 保存到切片，供引用跳转
- SSRF 校验（协议/内网 IP/DNS）、超时、重定向上限、页面大小和正文长度限制
- 跨导入按 `(user_id, url_hash)` 去重，已存在 `READY` 资料时条目标记 `SKIPPED / DUPLICATE_URL`
- 向量写入 Redis：`kb:chunk:{chunkId}` + `kb:user:{userId}:chunks`；共享到团队时同时写入 `kb:team:{teamId}:chunks`
- 资料 API：列表/统计/详情/切片/删除/重新索引；资料库页面支持搜索、状态/标签/文件夹/团队筛选、详情抽屉、切片查看和共享到团队
- 团队空间：创建团队、按邮箱添加成员或单次邀请码加入、OWNER/ADMIN/MEMBER 角色、资料共享/取消共享、团队标签/文件夹、团队资料库、整团队/团队标签/团队文件夹问答、团队解散、所有权转让；团队问答同时受个人配额和团队配额限制
- 本地文件夹导入：选择 Markdown/TXT/PDF 文件夹批量上传，适用于 Obsidian vault 和 Markdown 导出
- PWA：user-web 提供 `manifest.webmanifest`、图标和 service worker，可安装到桌面/移动端主屏
- 标签手动编辑：单篇加/删标签；标签管理支持重命名、改色、删除
- 问答取消、回答反馈、用户资料/密码、插件偏好、个人用量 CSV 导出
- 设置页已接入账户资料、密码修改和插件默认模式/范围（指定文件夹或标签）/站点黑名单；服务端偏好会应用到悬浮球

RAG 问答闭环已打通：

- `POST /api/v1/chat/stream`：SSE 事件 `meta / citation / delta / usage / done / error`
- DeepSeek 流式回答，复用本地 OfferDesk 配置（`shiye.ai.chat`，已 gitignore）
- 问答范围 ALL / ARTICLE / FOLDER / TAG / GENERAL / TEAM / TEAM_TAG / TEAM_FOLDER；资料库问答页支持全部、单篇、文件夹、标签、通用问答、团队资料库、团队标签和团队文件夹，个人检索按 `user_id` 过滤，团队检索按 `team_id` 和成员校验后过滤，单篇最多 3 个切片
- 多轮追问会结合最近用户问题做轻量检索改写；通用问答不检索资料库、不返回引用
- 混合检索：BGE-M3 向量召回 + MySQL ngram FULLTEXT 关键词召回 + RRF 融合（`migrations/V002__chunk_fulltext.sql`）
- BGE-reranker 二次重排：对 RRF 候选池（默认最多 20 条）调用 `BAAI/bge-reranker-v2-m3`，失败或未配置 key 时自动回退 RRF；引用分数为 rerank relevance score
- 回答引用与 `citations` 落库，包含标题、片段、分数、`charStart/charEnd`
- 会话/消息/引用持久化；问答页支持流式输出、引用卡片、会话列表
- AI 用量记账：`ai_usage` + `user_usage_monthly`，记录 token、单价快照、成本、耗时；每日定时聚合到 `ai_usage_daily`（默认回补 7 天）
- 用户月度配额和全站月度预算检查；问答页显示 token/成本进度
- `/usage/quota`、`/usage/records`、`/usage/summary` 已接入「用量」页面；趋势按 UTC 日期聚合，缺失日期补 0
- 资料上传：`POST /articles/upload` 支持 PDF / Markdown / TXT（≤20MB），保存到 `FILE_UPLOAD_DIR`，提取正文后进入切片、BGE-M3 向量化和 AI 摘要/标签流程；相同文件按 SHA-256 去重
- 扫描版 PDF：可选 Tesseract OCR（`OCR_ENABLED=true`，需要安装 `tesseract` 和 `chi_sim`/`eng` 语言包），默认关闭
- `POST /articles/{id}/reindex`：换 embedding 模型后重新抓取/切片/向量化

> **Embedding 默认是联调模式**：新环境未配置 key 时 `shiye.ai.embedding.provider=dev` 会生成确定性向量（模型名 `DEV-HASH-1024`），只用于跑通状态机，**不是 BGE-M3 语义向量**。
> 配置真实 BGE-M3（OpenAI 兼容 `/embeddings`）：
>
> ```powershell
> $env:EMBEDDING_PROVIDER="http"
> $env:EMBEDDING_BASE_URL="https://api.siliconflow.cn/v1"
> $env:EMBEDDING_API_KEY="你的 key"
> $env:EMBEDDING_MODEL="BAAI/bge-m3"
> $env:EMBEDDING_DIMENSION="1024"
> ```
>
> 本机已切换到 BGE-M3 并验证：切片 `embedding_model=BAAI/bge-m3`、维度 1024，中文查询能命中相关英文切片（相似度约 0.60/0.49/0.46）。key 只存在于本地忽略配置，不提交仓库。
>
> 切换模型后旧切片需要重建索引；`POST /articles/{id}/reindex` 已接入。默认用 Redis Hash 存向量并走应用层余弦；部署 Redis Stack 后可用 `VECTOR_STORE=redisearch` 启用 HNSW，启动时会校验索引维度/字段并自动重建。
>
> 可选开启 BGE-reranker（配置 `RERANK_*`，本地配置已开启）：
>
> ```powershell
> $env:RERANK_ENABLED="true"
> $env:RERANK_BASE_URL="https://api.siliconflow.cn/v1"
> $env:RERANK_API_KEY="你的 key"
> $env:RERANK_MODEL="BAAI/bge-reranker-v2-m3"
> $env:RETRIEVAL_RERANK_CANDIDATES="20"
> ```
>
> rerank 用量写入 `ai_usage.scene=RERANK`（当前成本记 0，token 计入月度用量）；接口失败只记 WARN 并回退 RRF，不影响问答。

资料整理（AI enrichment）已接入：

- 资料进入 `READY` 后异步调用 DeepSeek JSON 模式，生成 80-160 字中文摘要和 2-5 个标签
- 摘要覆盖抓取阶段的 meta/正文摘要；标签写入 `tags` / `article_tags`，同一用户复用同名标签
- 资料列表和详情返回 `tags`，`GET /api/v1/tags` 返回标签及资料数
- enrichment 失败、未配置 key 或配额不足时保留原摘要，不影响资料入库和检索
- 用量写入 `ai_usage.scene=SUMMARY`，记录 token、成本、耗时和 `article_id`

> 配置开关：`AI_ENRICHMENT_ENABLED`（默认 true，同时要求 `AI_ENABLED=true` 且配置 DeepSeek Key）、`AI_ENRICHMENT_MAX_INPUT_CHARS=6000`、`AI_ENRICHMENT_MAX_TAGS=5`。

管理后台已接入：

- 总览：用户/资料/切片数、今日调用/tokens/成本/错误率/P95、7 天趋势、来源拆分、最近失败
- 用户与配额：搜索、用量排序、调整月度 token/成本配额、重置密码（撤销 refresh token）、禁用/启用（禁用会撤销 refresh token）
- 用量与成本：按用户/来源/场景/状态筛选、汇总、来源/模型拆分、CSV 导出
- 书签导入：任务列表、条目详情、暂停/恢复/取消/失败重试
- 索引任务：书签导入条目状态；资料入库任务（上传/手动/URL/重建索引）展示阶段、状态和错误
- 模型配置：展示 Chat / Embedding / Rerank，在线编辑 base URL、模型、key（留空保持）、价格和开关；保存到 `system_settings`，user-api 5 秒内生效；保留连接测试
- 系统设置：注册开关、邀请码、默认新用户配额、全站月度预算、告警阈值、问答限流、每日 token 上限，以及 chunk 字数/重叠、topK、混合检索、rerank、强制引用；保存后 user-api 5 秒内生效
- RAG 评测：维护评测用例、创建异步运行，复用线上检索生成回答，计算 recall@5、引用准确率、LLM-as-judge 答案正确率、延迟和成本
- 审计日志：模型、系统设置、用户、导入、任务和评测操作的审计记录；支持 CSV 导出
- 团队审计：邀请、加入、移除、退出、角色变更、转让、解散和资料共享的独立流水
- 管理员与角色：`SUPER_ADMIN` / `OPERATOR` / `VIEWER`；创建管理员、编辑角色、启用/禁用、重置密码；降权/禁用下一次请求立即生效
- 团队与配额：查看团队所有者、成员数、本月 tokens/成本和配额，运营可调整团队配额

> 模型配置已支持在线编辑并写入 `system_settings`；key 在数据库中以 JSON 存储（管理端只返回掩码），生产环境应限制数据库访问权限。Embedding provider 切换仍需重启，修改模型/维度后需重建索引。

前端页面只有在 dev server 运行时才能打开；API 也不在时登录会提示“无法连接后端服务”。

## 监控与备份

- 健康检查：user-api/admin-api 的 `/actuator/health`
- 审计保留：admin-api 每日清理超过 `AUDIT_RETENTION_DAYS`（默认 180 天）的审计日志；`AUDIT_RETENTION_ENABLED=false` 可关闭
- Prometheus：`/actuator/prometheus`，已暴露 HTTP/JVM/Hikari/Redis 指标
- `deploy/docker-compose.yml` 含 Prometheus、Alertmanager 与告警规则：5xx、P95、AI 错误率、Webhook 失败；`ALERTMANAGER_WEBHOOK_URL` 配置转发地址
- HTTPS：`deploy/docker-compose.https.yml` + `deploy/Caddyfile`，本地已验证 `https://localhost` / `https://admin.localhost`，生产填真实域名和 `ACME_EMAIL`
- 备份与恢复：`deploy/scripts/backup.ps1` / `backup.sh`、`restore-verify.ps1`；已完成本机 MySQL 恢复演练
- 读接口压测：`scripts/load-test.mjs`；2,000 篇/6,000 切片、20 VUs 下 246 RPS、P95 159ms
- AI/RAG 压测：`scripts/mock-ai.mjs` + `scripts/load-test-chat.mjs`；10 VUs 下 229 请求、0 失败、15.27 RPS、P95 1111ms（服务端记录延迟平均 118ms）
- 压测记录：`docs/load-test-2026-11-21.md`、`docs/load-test-2026-11-27.md`
- RAG 评测：30 条回归用例，recall@5/引用/正确率 1.0，成本 ¥0.05028（见 `docs/rag-eval-2026-11-21.md`）
- 真实项目文档评测：10 份真实文档、18 条用例、真实 DeepSeek + BGE-M3；recall@5 1.0、答案正确率 0.9861、严格引用准确率 0.4907，平均 2712ms，总成本 ¥0.099686（见 `docs/rag-eval-2026-12-01-real-docs.md`）
- 真实并发基线：3 并发/10 请求，10/10 成功，P50 1889ms、P95 2797ms，103,092 tokens / ¥0.070468
- 前端已改为路由懒加载 + Element Plus 按需组件，主包从约 869KB 降到约 54KB（另有共享 client/select 块）
- 测试与压测说明：`scripts/README.md`
- 插件打包/上架：`docs/extension-release.md`；WXT 1.1.0 回归记录：`docs/extension-wxt-2026-12-01.md`

## 已知缺口（下一阶段）

- 仓库默认 embedding 仍是 `dev`；新环境需按上面说明配置 BGE-M3 API Key。本机已配置并验证。
- 默认仍是 Hash 向量 + 应用层余弦；数据量大时可启用 Redis Stack HNSW（个人/团队/标签/文件夹/单篇资料），未回填或索引异常时自动回退。
- 已做向量 + 关键词 + RRF 混合检索、BGE-reranker 二次重排、资料 AI 摘要/自动标签、插件当前页问答、书签新增/修改/删除自动同步和管理端模型在线配置。
- 管理端模型和系统设置均已支持在线编辑；预算告警已支持 Webhook，可在管理端测试发送。
- 邀请码注册已接入，生产当前为邀请制；邮箱验证、邮件找回密码和团队邀请邮件已接入阿里云 DirectMail（`noreply@myhyw.asia`，465 SSL）。SPF 已修正，回信地址已验证；未配置时明确返回 `50303` 或跳过发送，不假装成功。
- 扫描版 PDF：可选 Tesseract OCR 已接入；生产已启用（Tesseract 5.5 + `chi_sim`/`eng`），本地 3 份真实 PDF 和生产 1 份真实 PDF 已验证，见 `docs/ocr-test-2026-11-30.md` 和 `docs/production-2026-11-30.md`。
- 插件商店上架：v1.1.0（WXT）包、图标、Firefox 数据声明和上架文档已就绪；默认后端为 `https://shiye.myhyw.asia/api/v1`。还需要开发者账号、商店截图和审核；隐私政策 URL 使用 `https://shiye.myhyw.asia/privacy`。
- RediSearch HNSW 已接入并有 CI 集成测试；已完成 10 万切片本地规模测试（约 1.05GB / P95 4.83ms / 重建 5.8 分钟），见 `docs/hnsw-scale-2026-11-27.md`。4GB 生产服务器不建议直接上百万切片。
- 数据清理任务已接入：过期 refresh token、授权码、幂等键和结束超过 30 天的入库任务。
- 监控指标、告警规则、Alertmanager 转发、备份/恢复演练、团队 API smoke、Playwright 登录/业务/管理端 E2E、读接口和 AI/RAG 压测基线已接入；个人/团队/全站配额已加入预留流水与 15 分钟 TTL 回收；已完成项目文档真实语料评测，仍缺用户真实书签语料。
- 生产运维：`ops-check.sh` 每 5 分钟巡检站点/容器/磁盘/内存/备份/证书；GitHub Actions `uptime.yml` 做外部 HTTPS 拨测；阿里云云监控 agent 已运行。告警 Webhook 待配置。备份已覆盖 MySQL + Redis + uploads 卷并带 SHA-256，已完成非空恢复演练；异地 OSS/rclone 待配置。日志已轮转，API 已设 JVM 上限。
- 流式问答线程池已可配置（默认 core=16 / max=32 / queue=100）；流结束后同步写入消息/引用/用量，数据库写入会影响端到端延迟。
- 账号邮件能力已接入（邀请邮件、邮箱验证、邮件找回密码）；生产已配置阿里云 DirectMail，SPF/回信地址已验证，应用验证邮件已确认收到；SMTP 发送失败现在会抛出 `MailDeliveryException`，忘记密码/重发验证不再静默成功。
- 问答限流（10 次/分钟/用户）和管理端操作限流（60 次/分钟/管理员）已接入；管理员登录/刷新另有 10 次/分钟 IP 限流。
- 2026-11-22 代码审查修复了管理端编码路径权限绕过、团队会话配额绕过、GENERAL 问答、成员移除后团队历史访问、禁用用户立即失效、SSE 拒绝静默、未知接口 404 等问题，详见 `docs/code-review-2026-11-22.md`。
- 向量召回已改为每 500 个切片一次 Redis pipeline，团队关键词改为 JOIN `articles.team_id`，检索只取 READY 文章；入库 `vector_id` 改为一条 SQL 批量写入；重新抓取在 FETCH/PARSE 失败时保留旧 READY 资料；个人/团队配额和全站预算都已加入原子预留/释放；同一资料的入库/重建索引已加 Redis 单文章锁；评测 worker 会将超时 RUNNING 自动标记为 FAILED；移除/退出成员会撤销其未使用邀请码。
- Redis Stack 环境可启用 RediSearch HNSW：`VECTOR_STORE=redisearch`，首次启用时设 `VECTOR_BACKFILL=true` 回填 `vector_bin` 和团队 `team_id`；覆盖个人 ALL、团队、团队标签/文件夹、个人标签/文件夹/单篇资料，article 过滤超过 200 条或回填未完成时自动回退 pipeline。未启用时保持原行为。

## 下一步

生产已部署：`https://shiye.myhyw.asia`、`https://admin.myhyw.asia`、`https://panel.myhyw.asia`。剩余工作按优先级：

1. 观察 QQ/其他邮箱的垃圾箱与 `Authentication-Results`，确认 SPF/DKIM/DMARC 长期稳定；详见 `docs/smtp-setup.md`。
2. 配置 `OPS_ALERT_WEBHOOK_URL`（飞书/企微）和异地备份（OSS/rclone）；详见 `docs/ops-hardening-2026-12-01.md`。
3. 用真实用户资料重跑 30 条评测，并用真实 DeepSeek/BGE 验证延迟、限流和成本。
4. 插件 v1.1.0 在 Edge/Firefox 真实回归后替换旧版；商店上架；插件请求已统一走 background，生产 CORS 只保留 Web 域名。
5. 4GB 内存余量约 900MB，放量前扩容到 8GB；HNSW 等数据量到 3～5 万切片再评估。
6. 可选：阿里云 ACR 恢复一键发布；当前生产用固定版本 tag + 手工加载镜像。
