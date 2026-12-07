# PhotoCull AGENTS.md

## 项目是什么

以 Android 手机为唯一源头的旅拍连拍精选与双云同步工作台：手机端后台静默感知新照片、本地聚类并调用 Cloudflare Worker 云端 Gemini 接口评分；确认后废片通过 Android 系统回收站（`MediaStore.createTrashRequest`）安全删除，保留精选与单张自动同步至 OneDrive 与 Google Photos。

## 技术栈

- 移动端：原生 Android（Kotlin + Jetpack Compose + WorkManager + ForegroundService）
- 云端服务：Cloudflare Worker + D1 + private R2 + React 19 / Vite

## 目录

- `worker/` — Cloudflare Worker API（含 `/api/processor/ai-cull` Gemini 代理）与 GitHub OAuth 鉴权
- `web/` — 云端审核与状态前端
- `migrations/` — D1 数据库迁移脚本
- `android/` — 原生 Android（Kotlin + Compose）客户端（待建/演进）
- `docs/` — 部署与界面设计说明（见 `docs/design.md`）
- `tests/` — Worker 单元测试

## 本地验证

```bash
npm ci
npm test
npm run build
```

## 命名与文档

- 文档文件名保持小写、使用 `-` 连接，中文副本如需双语则加 `.zh-CN.md` 后缀。
- 不提交审计、复盘、交接或阶段计划文档。

## 不要做

- 不要在 Google Photos 接入 `photoslibrary.readonly` 或尝试读取/删除历史全库。
- 不要在代码、日志、APK 或配置文件中写入真实 OAuth 密钥、API Key、Refresh Token 或个人路径。
- 不要绕过系统回收站做静默硬删，也不要在 AI 判定异常时默认标记 `trash`。

<!-- content-boundary:begin -->
- 公开材料不出现真实账号、Bucket ID、Database ID 或个人域名前缀，统一使用占位符。
- 所有密钥与 Token 通过 `wrangler secret put` 或设备加密存储注入，不进入 Git。
<!-- content-boundary:end -->

## 提交与 PR

- Commit and PR titles use imperative Conventional Commits (`feat`, `fix`, `docs`, `refactor`, `test`, `chore`, `ci`) within 72 characters.
- Preserve required checks (`Repository hygiene`, `Gitleaks`, `pr-template`, `ai-review`, `risk-gate`, `CI`) and use feature branches (`<type>/<topic>`) for subsequent changes.
