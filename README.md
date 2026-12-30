# PhotoCull · 旅拍精选台

以 Android 手机端为唯一源头的旅行连拍 AI 筛选与双云同步工作台：**手机本地 = OneDrive = Google Photos 三端保持一致**。

- **手机端（原生 Android · Kotlin + Jetpack Compose）**：
  - 手机关闭 OneDrive 与 Google Photos 官方自动备份，由 PhotoCull 统一接管。
  - 通过 `WorkManager` + `ContentUriTriggers` 后台静默监听相册新增照片，结合拍摄时间窗 + dHash + RGB 色彩直方图对连拍聚类。
  - 非连拍单张自动归入待同步队列；连拍拼图发送至云端 Worker 获取 AI 评分并推送本地通知提醒审片。
  - 在原生灯箱页秒开本地原图确认「保留 / 淘汰」后：淘汰废片调用 Android 11+ 官方 `MediaStore.createTrashRequest` 弹系统回收站安全删除，保留精选通过 `ForegroundService`（`dataSync`）后台静默同步至 **OneDrive + Google Photos**。
  - 内置 **「朋友圈」AI 九宫格与文案生成器**：从近期/精选照片中智能挑出最多 9 张不重复的佳作并按九宫格节奏排布，生成 3 条自然中文文案，一键复制文案并调起系统分享发圈。
- **云端代理（Cloudflare Worker）**：
  - 托管多模态视觉评分（`POST /api/processor/ai-cull`）与朋友圈九宫格文案接口（`POST /api/processor/ai-moments`），模型调用统一走中央 AI 网关；`AI_GATEWAY_SECRET` 仅保存在 Cloudflare Worker Secret 中，永不打包进手机 APK。

## 架构简图

```text
Android 手机相册 (唯一源头，关闭 OneDrive / Google Photos 官方自动备份)
  ├─ 1. WorkManager (ContentUriTriggers + 定时兜底) 后台感知新照片
  ├─ 2. 本地 dHash + RGB 色彩直方图聚类（单张直入同步队列，连拍生成拼图）
  ├─ 3. 连拍拼图 ──▶ Cloudflare Worker (/api/processor/ai-cull) ──▶ AI 网关评分
  ├─ 4. 本地灯箱审片（秒开本地原图，绿圈 Keep / 红叉 Reject）
  └─ 5. 确认后执行：
        ├─ 淘汰废片 ──▶ Android MediaStore.createTrashRequest (系统回收站)
        └─ 保留精选 ──▶ ForegroundService 静默上传 OneDrive + Google Photos (appendonly)
```

## 快速开始

1. 云端 Worker 部署与密钥配置见 [部署指南](docs/setup.md)。
2. Worker 本地开发与测试：

```bash
npm install
npm test
npm run build
```

## 安全与边界

- **Google Photos 权限最小化**：仅使用 `https://www.googleapis.com/auth/photoslibrary.appendonly` 上传精选，不读写 Google Photos 历史全库，也不执行云端删除。
- **防误删兜底**：AI 解析失败或异常时全部默认 `keep`；Android 端仅通过 `MediaStore.createTrashRequest` 移入系统回收站（用户显式确认），绝不静默硬删。
- **只读验收**：供自动检查登录后页面的只读会话最长 5 分钟，拒绝所有写入；照片换成占位图，文字、文件名、时间和编号由服务器打码。放行字段列在 `worker/src/readonly.js`，未列出的一律不返回。
- **密钥隔离**：`AI_GATEWAY_SECRET` 仅保存在 Cloudflare Worker Secret；手机端 OAuth 凭据与设备 Token 加密保存在 Android 本地。

## 可选参考：Web 审片台（`web/`）

仓库同时保留了基于 Cloudflare Workers + D1 + R2 的中性灰网页灯箱前端（`web/`）与对应审片 API（`worker/`），作为开源用户的备选参考实现：

- **定位区别**：默认主方案以 Android 原生端作为唯一源头，直接读取本地原图并同步三端，Worker 仅作 AI 评分代理；`web/` 方案则展示了「任意客户端推预览图到 R2/D1 → 浏览器大屏挑片 → 确认后下发执行」的完整云端审片台形态。
- **按需启用**：不使用 Web 审片台时无需配置任何后台定时任务，也不产生额外费用；如需基于它接入自己的相册源或桌面端，可直接参考 `web/` 与 `worker/` 中的接口定义。
