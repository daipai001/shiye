# 拾页浏览器插件（WXT + Vue 3）

`user-extension-wxt` 是拾页插件 1.1.0 的重构版本，使用 **WXT 0.21 + Vue 3 + TypeScript + Shadow DOM**，支持 Chrome / Edge（MV3）和 Firefox（MV2）。

旧的 `frontend/user-extension`（1.0.1，原生 JS）保留作为回退版本；新功能只在本目录开发。

## 功能

- 授权码连接账号，access token 自动刷新，refresh token 轮换
- 资料库问答：全部资料、文件夹、标签、团队、团队标签、团队文件夹
- 当前页问答（正文只在提问时发送，不写入资料库）
- 通用问答（不检索资料库）
- 完整聊天面板：流式回答、引用、反馈、停止生成、失败重试
- 悬浮球可拖动，位置记忆；点击后展开为面板并隐藏球
- 面板从球所在角落展开，关闭后球回到面板对应角落
- 拖动面板标题栏可直接移动面板；四角均可拖拽缩放，尺寸记忆
- 关闭方式：点击面板外、`Esc`、标题栏「—」或底部「收起」
- 悬浮球带渐变、品牌标记、在线状态点和悬停提示
- 会话历史：最近会话、打开、重命名、删除、加载更多
- 收藏当前页：正文提取、去重、异步抓取/切片/索引
- 标签页 / 文件夹批量导入、50 条分批、实时任务进度条、成功/失败/跳过统计
- 任务运行中禁止再次手动导入，按钮显示“当前任务进行中…”；暂停任务可恢复
- 新建任务前按 READY 资料 URL 去重，整批已导入返回“已全部导入”，不再创建重复任务
- 最近导入默认每个文件夹只显示最新任务，可切换查看全部历史任务
- 支持删除单条历史任务和「清理历史」；只删任务记录，不删除已导入资料
- 失败原因提示（登录页/SPA/内网地址/站点拒绝抓取），支持任务条目查看和失败重试
- 失败项浏览器兜底：在后台标签页打开失败链接，复用当前浏览器登录态提取正文并回写资料库
- 兜底支持手动按钮，也可开启「失败后自动兜底」；需要保持设置页打开
- 书签新增/修改/移动/删除自动同步（单个主文件夹）
- 服务端插件偏好：悬浮球开关、默认模式、默认范围、快捷键、站点黑名单
- popup：连接状态、悬浮球开关、打开当前页面板、检查后端
- Chrome / Edge / Firefox 构建与 zip 打包

## 目录

```text
user-extension-wxt/
├─ entrypoints/
│  ├─ background.ts           # 默认设置、消息转发、书签自动同步
│  ├─ content/
│  │  ├─ index.ts             # Shadow DOM 挂载
│  │  ├─ FloatingApp.vue      # 悬浮球 / 聊天 / 历史 / 收藏
│  │  └─ style.css
│  ├─ options/                # 设置页（账号、偏好、书签导入、任务）
│  └─ popup/                  # 工具栏弹窗
├─ src/lib/
│  ├─ api.ts                  # API client、token refresh、SSE
│  ├─ storage.ts              # 本地设置与登录态
│  ├─ types.ts                # API / 插件类型
│  ├─ bookmarks.ts            # 书签树、文件夹、URL 去重
│  └─ page.ts                 # 当前页正文提取
├─ public/icons/              # 16/32/48/128 图标
├─ wxt.config.ts
└─ package.json
```

## 开发

```bash
cd frontend/user-extension-wxt
npm install
npm run dev            # Chrome/Edge 开发模式
npm run dev:firefox    # Firefox 开发模式
```

WXT 会自动打开浏览器并加载开发版扩展。首次运行需要 `wxt prepare`（`postinstall` 已包含）。

## 构建与加载

```bash
npm run build           # .output/chrome-mv3
npm run build:firefox   # .output/firefox-mv2
npm run zip             # .output/shiye-extension-<version>-chrome.zip
npm run zip:firefox     # .output/shiye-extension-<version>-firefox.zip + sources.zip
npm run compile         # vue-tsc 类型检查
```

仓库根目录也提供 `scripts/package-extension-wxt.ps1` / `.sh`，会构建两种目标并把 zip 复制到 `dist/`（Linux/macOS 用 `sh scripts/package-extension-wxt.sh`）。

Chrome / Edge：

1. 打开 `chrome://extensions` 或 `edge://extensions`
2. 开启开发者模式
3. 「加载已解压的扩展程序」→ 选择 `.output/chrome-mv3`
4. 打开插件设置，填授权码连接账号

Firefox：

1. 打开 `about:debugging#/runtime/this-firefox`
2. 「临时载入附加组件」→ 选择 `.output/firefox-mv2/manifest.json`
3. 或在 AMO 上传 `shiye-extension-<version>-firefox.zip`（源码包会一并生成）

已打开的标签页需要刷新后才会注入新的 content script。

## API 与 CORS

默认 API：`https://shiye.myhyw.asia/api/v1`，可在设置页「高级：API 地址」修改。

后端 `CORS_ALLOWED_ORIGINS` 只需包含 Web 来源：

```text
https://shiye.myhyw.asia,https://admin.myhyw.asia
```

插件 1.1.0 的所有 API / SSE 请求都从 background 发起，依靠 host permission 访问 API，不需要 `chrome-extension://*` 或 `moz-extension://*`。后端会放行扩展来源的非预检请求但不返回 CORS 头，扩展来源预检仍拒绝。

本地开发时把 `https://shiye.myhyw.asia` 换成 `http://localhost:15173`。

## 权限与隐私

- `bookmarks`：读取用户选择的浏览器书签文件夹
- `storage`：保存 token、本地设置和自动同步配置
- `host_permissions`：只包含拾页 API 域名；自定义 API 通过可选权限申请
- content script：在 http/https 页面注入悬浮球；站点黑名单可关闭
- 当前页正文只在「当前页问答」或「收藏当前页」时发送
- 不包含远程代码，所有逻辑随扩展包发布

Firefox 构建在 `browser_specific_settings.gecko.data_collection_permissions` 中声明了实际会传输的数据类型；上架 AMO 时隐私政策必须与声明一致。

隐私政策：`https://shiye.myhyw.asia/privacy`  
服务条款：`https://shiye.myhyw.asia/terms`

## 发布

构建、上架检查清单和商店说明见 `docs/extension-release.md`。
