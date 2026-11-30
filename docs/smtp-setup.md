# SMTP 配置指南（阿里云邮件推送 / Resend）

> 目标：让邮箱验证、找回密码、团队邀请邮件真正发出去。SMTP 未配置时，这些接口会明确返回 `50303`，不会假装成功。
>
> 推荐生产使用**阿里云邮件推送 DirectMail**：服务器在阿里云广州，SMTP 出口稳定，支持个人实名。

## 方案 A：阿里云邮件推送（推荐）

### 1. 开通与实名

1. 登录阿里云控制台，搜索“邮件推送 DirectMail”，开通服务。
2. 完成账号实名（个人实名即可）。
3. 进入“邮件推送 → 发信域名”，添加 `myhyw.asia`。
4. 按控制台提示完成域名验证（通常添加一条 TXT 记录）。

### 2. 配置 DNS

在阿里云云解析（或你的 DNS 服务商）添加以下记录。**SPF 只能有一条**；如果已有 SPF，把 `include:spf1.dm.aliyun.com` 合并进原记录。

| 类型 | 主机记录 | 记录值 | 说明 |
|---|---|---|---|
| TXT | `@` | `v=spf1 include:spf1.dm.aliyun.com -all` | 授权 DirectMail 发信 |
| TXT | `_dmarc` | `v=DMARC1; p=none; rua=mailto:1360555405@qq.com; fo=1` | 先观察，稳定后可改 `p=quarantine` |
| TXT | 控制台给出的 DKIM 主机记录 | 控制台给出的完整 DKIM 值 | 必须原样复制 |
| TXT | 控制台给出的域名验证记录 | 控制台给出的值 | 域名所有权验证 |

验证：

```bash
nslookup -type=TXT myhyw.asia 223.5.5.5
nslookup -type=TXT _dmarc.myhyw.asia 223.5.5.5
nslookup -type=TXT <DKIM主机记录> 223.5.5.5
```

> 如果使用 Cloudflare，邮件相关记录必须设为 **DNS only（灰云）**，不要走代理。

### 3. 创建发信地址和 SMTP 密码

1. “邮件推送 → 发信地址”创建 `no-reply@myhyw.asia`。
2. 在发信地址操作栏开启 SMTP，设置 SMTP 密码（不是邮箱登录密码）。
3. 记录：
   - SMTP 地址：`smtpdm.aliyun.com`
   - 端口：`465`（SSL）
   - 用户名：`no-reply@myhyw.asia`
   - 密码：刚设置的 SMTP 密码
   - 发件人：`no-reply@myhyw.asia`

阿里云 ECS 默认封禁 25 端口，**不要用 25**；用 465 SSL。

### 4. 写入生产环境

在服务器 `/opt/shiye/deploy/.env.production` 修改：

```dotenv
MAIL_ENABLED=true
MAIL_HOST=smtpdm.aliyun.com
MAIL_PORT=465
MAIL_USERNAME=no-reply@myhyw.asia
MAIL_PASSWORD=<SMTP密码>
MAIL_FROM=no-reply@myhyw.asia
MAIL_SMTP_AUTH=true
MAIL_SSL_ENABLED=true
MAIL_STARTTLS=false
APP_PUBLIC_URL=https://shiye.myhyw.asia
```

然后重建 user-api：

```bash
cd /opt/shiye/deploy
sudo docker compose --env-file .env.production -f docker-compose.yml \
  up -d --no-deps --force-recreate user-api
```

### 5. 验证清单

- [ ] `https://shiye.myhyw.asia/api/v1/health` 返回 UP。
- [ ] 注册一个新账号，能收到“验证你的拾页邮箱”。
- [ ] 点击验证链接后 `emailVerified=true`。
- [ ] 退出后用“忘记密码”收到重置邮件，链接能打开并重置。
- [ ] 团队邀请填写邮箱后能收到邀请邮件。
- [ ] 邮件头 `Authentication-Results` 中 SPF/DKIM/DMARC 均为 pass。
- [ ] 检查垃圾箱；如果进垃圾箱，先完善 DKIM/DMARC 和发信内容。

## 方案 B：Resend（海外，备选）

适合不想用阿里云邮件推送、且主要用户使用 Gmail/Outlook 的场景；国内邮箱到达率需实测。

1. 注册 Resend，添加并验证 `myhyw.asia`。
2. 按 Resend 控制台添加 SPF/DKIM/DMARC。
3. 创建 API Key。
4. 生产环境：

```dotenv
MAIL_ENABLED=true
MAIL_HOST=smtp.resend.com
MAIL_PORT=465
MAIL_USERNAME=resend
MAIL_PASSWORD=<Resend API Key>
MAIL_FROM=no-reply@myhyw.asia
MAIL_SMTP_AUTH=true
MAIL_SSL_ENABLED=true
MAIL_STARTTLS=false
```

## 常见问题

| 现象 | 排查 |
|---|---|
| 连接超时 | 安全组/本机防火墙放行 465；不要用 25 |
| `535 Authentication failed` | 用户名必须是发信地址；密码是 SMTP 密码，不是登录密码 |
| 进垃圾箱 | SPF 只能一条；DKIM 必须验证通过；DMARC 先 `p=none`；避免营销词和过多链接 |
| 链接指向 localhost | `APP_PUBLIC_URL` 必须是 `https://shiye.myhyw.asia` |
| 接口仍返回 50303 | `MAIL_ENABLED` 未生效，重建 user-api 并确认容器 env |

## 配好后把这几项发我

- SMTP host、port
- 用户名、SMTP 密码
- 发件人地址
- SSL 还是 STARTTLS

我写入服务器 `.env.production`（600），重建 user-api，并实际验证注册验证、找回密码和团队邀请三封邮件。
