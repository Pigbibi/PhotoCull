# PhotoCull 部署与接入指南

## 1. 手机端设置（Android 11+）

1. 关闭系统内 **OneDrive** 和 **Google Photos** 官方 App 的自动备份（防止未筛选的连拍废片抢先上传到云端）。
2. 安装由 GitHub Actions 构建的 PhotoCull Android APK。
3. 在手机系统设置中为 PhotoCull 开启：
   - **电池 / 省电策略**：设为「无限制」；
   - **自启动** 与 **通知权限**：开启（用于 `WorkManager` 后台静默同步与新连拍提醒）。

## 2. 部署 Cloudflare Worker（云端 AI 评分代理）

建议复制 `wrangler.jsonc` 为本地未跟踪的 `wrangler.local.jsonc`（已在 `.gitignore` 忽略），填入实际 `account_id`、`database_id`、`ALLOWED_GITHUB_LOGINS` 和部署后的 `APP_ORIGIN`：

```bash
npm install
npm run build

npx wrangler d1 create photocull
npx wrangler r2 bucket create photocull-previews
npx wrangler d1 migrations apply photocull --remote --config wrangler.local.jsonc

npx wrangler secret put GITHUB_CLIENT_ID --config wrangler.local.jsonc
npx wrangler secret put GITHUB_CLIENT_SECRET --config wrangler.local.jsonc
npx wrangler secret put SESSION_SECRET --config wrangler.local.jsonc
npx wrangler secret put PROCESSOR_TOKEN --config wrangler.local.jsonc
npx wrangler secret put AI_GATEWAY_URL --config wrangler.local.jsonc
npx wrangler secret put AI_GATEWAY_SECRET --config wrangler.local.jsonc

npx wrangler deploy --config wrangler.local.jsonc
```

`AI_GATEWAY_URL` 是中央 AI 网关（[AiTaskService](https://github.com/CodeGovernanceLab/AiTaskService)）的地址；`AI_GATEWAY_SECRET` 与网关为调用方 `photocull` 保存的 `PHOTOCULL_GATEWAY_SECRET` 相同，至少 32 个字符。两者缺一时，照片默认全部保留。

也可以从 `main` 分支运行 GitHub Actions 的 `Cloudflare Workers Deploy`，在 `web-production` Environment 中配置：
- `CLOUDFLARE_ACCOUNT_ID`
- `CLOUDFLARE_API_TOKEN`
- `CLOUDFLARE_WRANGLER_CONFIG`

## 3. Microsoft Entra 应用（OneDrive）

1. 在 Azure Portal / Microsoft Entra 注册应用，支持个人 Microsoft 账号（`consumers`），在「身份验证 -> 允许公共客户端流」中开启 **是**。
2. 授予 Microsoft Graph 委托权限：`Files.ReadWrite`、`offline_access`。
3. 在 PhotoCull Android App 中填入 `MS_CLIENT_ID` 并通过设备码登录完成授权（无需 Client Secret）。

## 4. Google Photos API（仅追加上传）

1. 在 Google Cloud Console 启用 **Photos Library API**。
2. OAuth 同意屏幕仅申请最小权限 Scope：
   - `https://www.googleapis.com/auth/photoslibrary.appendonly`
3. 创建桌面/移动 OAuth 客户端并在 PhotoCull Android App 中完成授权。
