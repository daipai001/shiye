# WXT 插件 1.1.0 本地回归记录（2026-12-01）

## 环境

- Windows 11 + Node 20.20.2 + npm 10.8.2
- WXT 0.21.5、Vue 3.5.46、vue-tsc 2.2
- Edge（Playwright 1.65.1 驱动，加载 `.output/chrome-mv3`）
- 本地 `shiye-user-api`（MySQL 127.0.0.1:13306、Redis 127.0.0.1:16379、AI 关闭）
- 测试账号：`ext-e2e@shiye.local`（本地库，邮箱已验证）

## 自动化结果

| # | 场景 | 结果 |
|---|---|---|
| 1 | `npm run compile`（vue-tsc） | 通过 |
| 2 | `npm run build`（Chrome/Edge MV3） | 通过，约 227 KB |
| 3 | `npm run build:firefox`（Firefox MV2） | 通过，约 227 KB |
| 4 | 授权码连接、账号信息、配额、服务端偏好 | 通过 |
| 5 | 读取浏览器书签、选择文件夹、2 条导入、任务列表 | 通过 |
| 5.1 | 60 条书签跨 50 条批次导入（2 批） | 通过，任务 total=60 |
| 6 | 内容脚本注入、悬浮球、打开面板 | 通过 |
| 7 | 会话历史列表、打开历史消息 | 通过 |
| 8 | 回答反馈（`POST /messages/{id}/feedback`） | 通过，数据库写入 `UP` |
| 9 | 收藏当前页（`POST /articles/collect`） | 通过，资料 #2014 创建；重复收藏返回 duplicate |
| 10 | 当前页问答请求（AI 关闭，错误展示） | 通过，正文提取和错误提示正常 |
| 11 | Popup 连接状态、配额、用户信息 | 通过 |
| 12 | Mock SSE：meta / citation / delta / usage / done | 通过，流式文本和引用渲染正确 |
| 13 | Mock SSE：点击引用打开原文 | 通过，background 打开新标签页 |
| 14 | Mock SSE：停止生成 + `POST /chat/{requestId}/cancel` | 通过，显示“已停止”并保留部分回答 |
| 15 | 流式请求遇到 401 → refresh → 重试 | 通过，token 更新且面板消息未被重置 |
| 16 | 连续新增 2 个书签自动同步 | 通过，background 串行排队，合并为 1 个任务（total=2） |
| 17 | 书签文件夹 `browser=EDGE` 入库 | 通过；后端已支持 `FIREFOX` 枚举 |
| 18 | 向 `RUNNING` 导入任务继续追加 | 通过，任务 total 50 → 51；后端允许 PENDING/RUNNING 追加 |

## 关键架构修正

最初 content script 直接 `fetch` 拾页 API，在普通网页上会带上页面 Origin，被 CORS 拦截。现改为：

- content script → `browser.runtime.sendMessage` / `runtime.connect`
- background 统一加 Bearer token、refresh token、执行 fetch 和 SSE
- 非流式响应以 `{status,text}` 返回 content script
- 流式响应由 background 解析 SSE，再通过 port 转发事件

这样 Chrome/Edge/Firefox 都不依赖网页 Origin 的 CORS；生产 CORS 只保留 Web 域名，扩展 background 依靠 host permission 访问 API。

另外：

- token 刷新只写 access/refresh token，不写 `shiyeUser`，避免刷新时重置打开的面板。
- 书签自动同步在 background 串行排队；连续新增会追加到同一个任务。
- 书签导入允许向 `PENDING` / `RUNNING` 任务追加，避免大文件夹跨批次时 worker 已启动导致失败。
- 权限收窄为 `bookmarks`、`storage` + 拾页 API host；自定义 API 使用可选权限。

## 生产部署（2026-12-01）

- PR #1 已合并，`main` CI 9/9 通过。
- tag `v0.48.0`，CD 已构建并推送镜像。
- 生产 `shiye-user-api` 已升级到 `v0.48.3`（浏览器兜底、40905 重复判定、历史任务删除/清理），健康检查 `UP`。
- 生产 CORS 已验证：
  - `chrome-extension://test` → 200
  - `moz-extension://test` → 200
- Edge 生产冒烟通过：授权码连接、配额、通用问答、会话创建与清理。
- 生产只重建了 `user-api`；其他服务仍为 `v0.47.0`，不影响运行。
- `.env.production` 已备份为 `deploy/.env.production.bak.20261201162041`。

## 体验改进（同日晚）

- 悬浮球支持拖动，位置保存到 `chrome.storage.local`，切换页面后保持。
- 面板四个角都支持拖拽缩放，宽高保存；默认 480 × 640。
- 面板打开时隐藏球，从球所在角落展开；关闭后球回到面板对应角落。
- 拖动标题栏可直接移动面板；球位置随面板角落更新，重新打开位置一致。
- 关闭方式：点击面板外、`Esc`、标题栏「—」或底部「收起」。
- 面板增加纸张质感、品牌标记、更宽的消息区和更大的字号/行距。
- Edge mock 回归：拖动球、点击球展开并隐藏球、拖动标题栏、点击外部关闭、底部收起、四角缩放、Esc 全部通过；生产冒烟问答通过。
- 书签导入任务改为实时进度条（已处理/总数、成功/失败/跳过）；运行中的任务自动追加，暂停任务可恢复；失败时提示 SPA/登录页/内网页面的限制。
- 新增失败项浏览器兜底：后台标签页打开失败链接 → content script 提取正文 → `POST /bookmark-imports/{id}/items/{itemId}/collect` 回写并标记 READY；支持手动和自动开关（默认关闭），自动时需保持设置页打开。
- 兜底链路已验证：本地后端接口（失败条目 126 → READY，任务成功数增加）、Edge 扩展 mock 全流程（打开 8899 页面、提取 836 字、回写成功）、生产 `v0.48.1` 路由和 CORS 预检正常。
- 导入交互收口：任务运行中禁用再次导入；新建任务按 READY 资料 URL 去重，全重复返回 `40905`；任务列表默认每个文件夹只显示最新一条，可切换全部历史。
- 原生弹窗全部移除：设置页确认框改用 Element Plus `ElMessageBox`，内容面板重命名/删除改用 Shadow DOM 内的复用 Vue 对话框。
- 生产 `v0.48.2` 已部署；Edge 回归：运行中任务按钮禁用、实时进度、浏览器兜底 Element 确认框、任务列表只看最新。
- `v0.48.3` 新增 `DELETE /bookmark-imports/{id}` 和 `POST /bookmark-imports/cleanup`；本地验证删除单条（11→10）和批量清理（10→0），条目删除、资料保留；生产 cleanup 返回 200、无效任务 DELETE 返回 404。
- Firefox 161 真机回归通过：临时安装扩展、授权码连接、读取 6 个书签文件夹、导入 1 条并完成（READY）、悬浮球面板和配额加载正常。
- 修复 Firefox 下 Vue 响应式对象写入 `storage.local` 触发 `DataCloneError`、连接后邮箱空白的问题（写入前 `toRaw`）。
- 悬浮球增加渐变、内圈、品牌标记、在线状态点和悬停「问一问」提示。
- 面板移动、窗口变化时用 180ms 过渡平滑跟随。

## CORS 收口（2026-12-07）

- 生产 `shiye-user-api` 已升级到 `v0.48.5`（`ExtensionAwareCorsFilter`），健康检查 `UP`。
- 生产 CORS 只保留 `https://shiye.myhyw.asia`、`https://admin.myhyw.asia`；不再包含 `chrome-extension://*` / `moz-extension://*`。
- 验证结果：
  - `chrome-extension://test` / `moz-extension://test` 预检 → 403
  - `https://shiye.myhyw.asia` 预检 → 200
  - 扩展 background 实际请求（带扩展 Origin）→ 正常通过，返回 `Vary: Origin`，不返回 `Access-Control-Allow-Origin`
- 设置页、弹窗、内容面板的 API / SSE 全部走 background；扩展来源预检即使配置误加通配符也会被硬拒绝。
- 生产 Edge / Firefox 161 回归通过：设置页授权连接、邮箱与配额、书签读取、导入 1/1、悬浮球面板。
- 兼容性实测：1.0.1 旧扩展的 options/popup 在 CORS 收窄后仍可连接生产、读取书签；旧 content script 的直连需升级 1.1.0。
- 体积优化：设置页 Element Plus 改为按需引入，options CSS 362.7 KB → 51.6 KB，Chrome 构建总大小约 704.8 KB → 386.3 KB；确认框样式已验证。

## 尚未验证

- Chrome Web Store / Edge Add-ons / Firefox AMO 上架和审核
- 自定义 API 域名授权弹窗（Chrome `permissions.request`）的交互回归
