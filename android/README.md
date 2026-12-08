# TokiKey Android 原生客户端（Phase 2 已交付）

基于 **Kotlin + Jetpack Compose + Material 3** 构建的原生 Android 端，与 PC 桌面端（Tauri v2）及 Go 自建同步服务端 100% 共享 [`../spec/vault-sync-spec-v1.md`](../spec/vault-sync-spec-v1.md) 协议与 [`../spec/test-vectors.json`](../spec/test-vectors.json) 测试向量。

## 两种构建变体（独立包名，可同机共存）
- **完整版（`full` / `cn.tokikey.android`）**：支持用户自行填入自建同步服务端地址进行跨端同步；留空地址时零网络请求。
- **纯离线版（`offline` / `cn.tokikey.android.offline`）**：Manifest 彻底移除 `android.permission.INTERNET` 权限，系统级强制纯离线。

## 核心功能
- 全协议：TOTP（SHA1/256/512）、HOTP、Steam Guard、`otpauth://`、Google Authenticator 迁移码（`otpauth-migration://`）双向编解码。
- 视觉与交互（与 PC 端 Blink 风格统一）：跟随系统/深/浅色、Blink 同款 5 色强调色、**自定义背景壁纸（清晰度/不透明度可调）**、**1/2/3 列与「仅头像+令牌 / 头像+昵称+令牌」切换**、添加/修改自定义头像与昵称、单击复制（带 Android 13+ 敏感剪贴板标记）、长按弹出操作菜单（修改/保存单条备份/二维码/置顶/删除）。
- 扫码与安全：CameraX + ZXing 实时扫码、相册二维码识别（透明底合成白底 + 自动补白边 + 反色兜底）、指纹/系统锁（`BiometricPrompt`）、`FLAG_SECURE` 防截屏开关、免密与 `Argon2id + AES-256-GCM` 主密码加密自由切换。

## 源码构建（WSL2 / Linux）
```bash
bash ./scripts/build-android.sh
```
所有 Gradle 产物隔离在 WSL 缓存目录 `~/.cache/tokikey-build/`，构建完成后自动输出 APK 至 `../releases/android/`。
