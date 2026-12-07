# 浏览器插件发布说明

当前版本：**1.1.0**（WXT + Vue 3 重构版）
源码目录：`frontend/user-extension-wxt/`
回退版本：`frontend/user-extension/`（1.0.1 原生 JS，保留但不再开发新功能）

## 1. 插件一定要部署到服务器吗？

1. **插件文件本身**：不需要自己部署。内测可直接加载解压目录；公开使用建议上架 Chrome Web Store / Edge Add-ons / Firefox AMO，由商店托管和更新。
2. **拾页后端 API**：公开使用必须有公网 HTTPS 后端，否则无法登录、导入书签或问答。
3. **自动更新**：上架商店后由商店负责。私有 zip 分发需要手动更新；自建 CRX 自动更新需要签名和 `update_url`，不推荐。

## 2. 构建

```bash
cd frontend/user-extension-wxt
npm ci
npm run compile        # vue-tsc 类型检查
npm run build          # Chrome / Edge MV3
npm run build:firefox  # Firefox MV2
npm run zip            # Chrome / Edge zip
npm run zip:firefox    # Firefox zip + 源码 zip
```

也可以在仓库根目录一键打包：

```powershell
.\scripts\package-extension-wxt.ps1
```

```bash
sh scripts/package-extension-wxt.sh
```

产物：

| 产物 | 路径 |
|---|---|
| Chrome / Edge | `.output/chrome-mv3/` |
| Firefox | `.output/firefox-mv2/` |
| Chrome / Edge 包 | `.output/shiye-extension-<version>-chrome.zip` |
| Firefox 包 | `.output/shiye-extension-<version>-firefox.zip` |
| Firefox 源码包 | `.output/shiye-extension-<version>-sources.zip` |

版本号只改 `frontend/user-extension-wxt/package.json` 的 `version`；WXT 会写入 manifest。

## 3. 本地加载

Chrome / Edge：

1. 打开 `chrome://extensions` 或 `edge://extensions`
2. 开启开发者模式
3. 「加载已解压的扩展程序」→ 选择 `frontend/user-extension-wxt/.output/chrome-mv3`
4. 打开插件设置页，确认 API 地址后填入授权码
5. 刷新已打开的网页，右下角出现「拾」悬浮球

Firefox：

1. 打开 `about:debugging#/runtime/this-firefox`
2. 「临时载入附加组件」→ 选择 `.output/firefox-mv2/manifest.json`
3. 正式发布上传 `.output/shiye-extension-<version>-firefox.zip`（AMO 审核会要求源码包）

## 4. 生产配置

后端 `.env`：

```text
CORS_ALLOWED_ORIGINS=https://shiye.myhyw.asia,https://admin.myhyw.asia
```

本地开发：

```text
CORS_ALLOWED_ORIGINS=http://localhost:15173,http://127.0.0.1:15173
```

插件 1.1.0 的所有 API / SSE 请求都从 background 发起，依靠 host permission 访问 API，不需要扩展来源 CORS。`chrome-extension://*` / `moz-extension://*` 不应再出现在生产白名单。

后端 `ExtensionAwareCorsFilter` 会让扩展来源的**非预检**请求通过，但不返回 `Access-Control-Allow-Origin`；扩展来源预检仍返回 403。不要为了兼容旧版重新加回扩展来源白名单。

> **兼容性**：1.0.1 的 options/popup 已实测可在无扩展来源 CORS 的情况下直连（依赖 host permission）；旧版 content script 若直接 fetch 仍受页面 CORS 限制，建议升级到 1.1.0。

插件默认 API：`https://shiye.myhyw.asia/api/v1`。
设置页「高级：API 地址」可改成本地 `http://localhost:18080/api/v1`。

`manifest` 的 `host_permissions` 只包含拾页 API 域名；Firefox 构建会把 host 权限合并到 `permissions`。

## 5. Firefox 数据声明

Firefox 从 2025-11-03 起要求新扩展在 manifest 中声明数据收集类型。当前声明：

```json
"data_collection_permissions": {
  "required": [
    "authenticationInfo",
    "personallyIdentifyingInfo",
    "personalCommunications",
    "browsingActivity",
    "websiteContent",
    "bookmarksInfo"
  ]
}
```

含义：

- 账号连接、邮箱、聊天问题/回答
- 当前页 URL 和正文（仅在用户主动提问/收藏时）
- 用户选择的浏览器书签和文件夹名称
- 不包含广告、统计 SDK 或远程代码

上架 AMO 时隐私政策、商店描述必须与上述声明一致。若后续去掉某项传输，需要同步删减声明。

## 6. 上架检查清单

- [x] WXT + Vue 3 + TypeScript 重构，Chrome/Edge/Firefox 可构建
- [x] 版本 1.1.0，`npm run compile` 通过
- [x] 16/32/48/128 图标
- [x] Chrome / Edge MV3 与 Firefox MV2 打包
- [x] 会话历史、反馈、停止生成、失败重试、用量显示
- [x] 书签导入、任务进度、失败重试、自动同步
- [x] 服务端插件偏好与站点黑名单
- [x] Firefox 161 真机回归（临时安装、授权连接、书签读取、导入、悬浮球）
- [ ] Chrome Web Store 开发者账号
- [ ] Edge Add-ons 开发者账号
- [ ] Firefox AMO 开发者账号
- [ ] 商店截图：悬浮球问答、会话历史、当前页问答、书签导入、设置页
- [ ] 权限说明、单一用途说明、测试账号
- [ ] 隐私政策与服务条款 URL 在商店后台填写
- [x] 插件 API / SSE 统一走 background，生产 CORS 不再包含扩展来源

## 7. 权限说明

- `bookmarks`：读取用户选择的浏览器书签文件夹，用于导入和自动同步。
- `storage`：保存 access/refresh token、API 地址、悬浮球开关、自动同步配置。
- `host_permissions`：只允许访问拾页 API；自定义 API 通过可选权限申请。
- content script：在 http/https 页面注入悬浮球；站点黑名单中的域名不显示。
- 不申请 `tabs`、`history`、`cookies`、`webRequest` 等权限。

## 8. 隐私

- 不保存用户密码；授权码换取 token，token 存在 `chrome.storage.local`。
- 当前页正文只在用户点击「当前页问答」或「收藏当前页」时发送。
- 书签只读取用户选择的文件夹，导入后由服务端抓取和索引。
- 插件不包含远程代码，所有逻辑随扩展包发布。
- 用户可在网页端「设置 → 数据与账号」导出数据或注销账号。

隐私政策：`https://shiye.myhyw.asia/privacy`
服务条款：`https://shiye.myhyw.asia/terms`

## 9. 验证记录

WXT 1.1.0 的本地回归、CORS 架构修正和未验证项见 `docs/extension-wxt-2026-12-01.md`。

## 10. 发布流程

1. 修改 `frontend/user-extension-wxt/package.json` 版本号。
2. 运行 `npm run compile`、`npm run build`、`npm run build:firefox`、`npm run zip`、`npm run zip:firefox`。
3. 在 Edge / Chrome 加载 `.output/chrome-mv3` 做回归：
   - 授权码连接、刷新 token
   - 资料库 / 当前页 / 通用问答
   - 会话历史、重命名、删除、反馈
   - 收藏当前页
   - 书签读取、分批导入、任务重试/取消
   - 自动同步新增/修改/删除
   - 悬浮球开关、快捷键、站点黑名单
4. 在 Firefox 临时加载 `.output/firefox-mv2/manifest.json`，确认 CORS 和书签 API。
5. 上传商店包；Firefox 同时上传源码包。
6. 上架后观察 1～2 天错误率和用户反馈，再移除旧版 `frontend/user-extension`。
