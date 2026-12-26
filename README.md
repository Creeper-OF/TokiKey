<p align="center">
  <img src="./assets/tokikey_logo.png" alt="时之钥 TokiKey" width="112" />
</p>

<h1 align="center">时之钥 / TokiKey（時の鍵）</h1>

<p align="center">
  本地优先、反生态捆绑、跨端互通的二步验证（2FA / OTP）验证器套件<br/>
  <strong>Windows 桌面端 · Android 原生端（完整版 / 零联网纯离线版） · Go 单文件自建同步服务端（含飞牛 fnOS <code>.fpk</code>）</strong>
</p>

---

## 核心特性

- **本地优先，永不死锁**：无需注册官方云账号，纯离线开箱即用；彻底告别「恢复备份需要登录账号 → 登录账号要看验证器」的死循环。
- **全协议兼容，零锁定导出**：完整支持 `TOTP`（SHA1 / SHA256 / SHA512）、`HOTP`、`Steam Guard`；支持 `otpauth://`、Google Authenticator 迁移码（`otpauth-migration://`）、单条二维码、明文 JSON 及加密 `.tokivault` 随时自由迁出。
- **主密码加密由用户自选**：本地可在「免密极速模式」与「主密码加密保险库（Argon2id + AES-256-GCM）」之间自由切换。
- **全端统一去重与防风暴增量同步（v1.4.0）**：
  - 按 `Secret + Type + Algorithm + Digits + Period` 内容指纹去重，确定性墓碑机制杜绝多设备反复推送风暴；
  - 仅在有变更时发起增量传输，内容完全一致时零上下行流量、不增加远端版本号；
  - PC、Android 与服务端均保留设备级变更记录，服务端自动滚动保留最近 **30 份历史快照** 支持一键回滚。
- **独立自建同步服务端（Go 单文件，零 CGO）**：
  - 内嵌 Blink 风格 Web 控制台，支持首次初始化超级管理员、多用户邀请制隔离、多空间管理与一键生成 `tokikey-sync://pair` 配对二维码；
  - 原生 **HTTP (`:18720`) + 独立 HTTPS (`:18721`) 双端口并行**，支持 NAS 本地证书目录浏览与自动续签热重载；
  - 7 天滚动安全审计日志、分桶防爆破限流、公网隐藏管理面开关、PROXY Protocol v1/v2 真实源 IP 还原（仅信任私网/回环转发节点）。

## 全平台版本矩阵（统一语义版本 `v1.7.0`）

| 平台 | 技术栈 | 当前状态 | 发布包 |
| :--- | :--- | :--- | :--- |
| **Windows 桌面端** | Rust (`tokikey-core`) + Tauri v2（含应用内热替换自动更新、品牌头像、开机自启 & 双镜像站） | `v1.7.0` 已发布 | `tokikey-desktop-windows-x64-v1.7.0.zip` |
| **Android 完整版** | Kotlin + Jetpack Compose（手机/平板自适应 + 品牌头像 + 应用内下载直调安装器 & 双镜像站） | `v1.7.0` 已发布 | `tokikey-android-full-v1.7.0.apk` |
| **Android 纯离线版** | Kotlin + Jetpack Compose（手机/平板自适应 + 品牌头像自动匹配，无 `INTERNET` 权限） | `v1.7.0` 已发布 | `tokikey-android-offline-v1.7.0.apk` |
| **自建同步服务端** | Go 静态单文件（x86_64 / ARM64 / Windows，含 Web 端直连/双镜像站检查更新） | `v1.7.0` 已发布 | `tokikey-server-*` / Docker |
| **飞牛 fnOS NAS 包** | fnOS `.fpk`（x86 / ARM，支持桌面内嵌窗口） | `v1.7.0` 已发布 | `tokikey-fnos-1.7.0-{x86,arm}.fpk` |
| **iOS 原生端** | SwiftUI（对齐 `spec/vault-sync-spec-v1.md`） | 规划中 | 见 [`ios/README.md`](./ios/README.md) |

## 快速开始

### 1. Windows 桌面端
1. 从 [GitHub Releases](../../releases) 下载 `tokikey-desktop-windows-x64-v1.7.0.zip` 并解压，双击 `tokikey-desktop.exe` 即用（Windows 10/11 内置 Edge WebView2 即可运行）。
2. 点击 **+**（「添加令牌 / 添加服务器」）或直接按 **Ctrl+V** 粘贴：
   - 令牌二维码截图 / `otpauth://` / `otpauth-migration://` 链接；
   - 自建服务端生成的配对二维码或 `tokikey-sync://pair?...` 链接，自动填入同步配置。
3. 内置 70+ 常见服务离线矢量品牌头像自动匹配（上传自定义头像优先）；左下角侧栏、系统托盘右键菜单与「安全与偏好」均可一键开关 **Windows 开机自启**；检查更新支持 **直连 GitHub + 双镜像站** 自由切换，并支持**应用内进度条下载 + SHA-256/CRC32 校验后原地热替换自动重启升级**。
4. 如需便携数据模式，在 `tokikey-desktop.exe` 同目录新建空文件 `portable.flag`。

### 2. Android 客户端（手机 & 平板自适应）
- **完整版**（`cn.tokikey.android`）：适配手机与 Android 平板（手机点击左上角「时之钥」图标即可滑出左侧边栏，大屏自动常驻左侧玻璃导航栏 + 常驻搜索栏 + 最高 5 列布局与高清壁纸内存安全降采样）；内置 70+ 常见服务离线矢量品牌头像，按服务名/账号自动匹配（用户上传自定义头像始终优先）；支持相机扫码、相册识码、一键扫码配对、独立「隐私与安全开关」菜单、启动自动检查更新及直连 / 镜像站双节点切换；不填写服务端地址时同步零流量。
- **纯离线版**（`cn.tokikey.android.offline`）：构建时移除 `INTERNET` 权限，系统级零联网，可与完整版同机共存。

### 3. 自建同步服务端

#### 方式 A：单文件直接运行（Linux / NAS / Windows）
```bash
./tokikey-server-linux-amd64 -addr :18720 -data ./tokikey-server.json
# 浏览器打开 http://<你的内网IP>:18720/ 完成首次超级管理员初始化
```

#### 方式 B：飞牛 fnOS 一键安装 `.fpk`
1. 在飞牛应用中心选择「手动安装」，上传 `tokikey-fnos-1.7.0-x86.fpk`（ARM 设备选 `-arm.fpk`）。
2. 安装后可直接从飞牛桌面图标打开内嵌管理窗口，或访问 `http://<NAS内网IP>:18720/`。
3. 如需公网 HTTPS 同步，可在控制台「HTTPS 与站点」启用独立 HTTPS 端口（默认 `:18721`），配置对外地址（例如 `https://auth.example.com:18721`）并选择本地证书路径（支持自动续签热重载）。

#### 方式 C：Docker Compose
```bash
cd server/deploy
docker compose up -d --build
```
反向代理与 systemd 示例见 [`server/deploy/`](./server/deploy/)（使用 `auth.example.com` / `10.0.0.1` 作为示例占位）。

## 目录结构

```text
TokiKey/
├── spec/          # Vault v1 协议规范与跨语言测试向量（Rust / Kotlin / Go 共享契约）
├── core/          # Rust 共享核心库（OTP / 加解密 / 迁移码 / 确定性去重合并）
├── desktop/       # Tauri v2 Windows 桌面端
├── android/       # Kotlin + Jetpack Compose 原生 Android 端（full / offline 双风味）
├── server/        # Go 自建同步服务端、Web 控制台与 fnOS .fpk / Docker / 反代部署模板
├── ios/           # iOS 原生端规划入口
├── docs/          # 全平台开发计划书与移动端交接指南
├── scripts/       # 跨平台构建、打包与自检脚本
└── tests/         # 端到端同步与 fnOS .fpk 回归测试
```

## 源码构建与测试

```bash
# 运行 Rust 核心测试与 Go 服务端全部测试
bash ./scripts/test-all.sh

# 构建 Go 服务端（3 平台）与飞牛 fnOS .fpk（x86 + arm）
python3 ./scripts/build-fpk.py

# 构建 PC 桌面端（WSL2 交叉编译 Windows x64）
bash ./scripts/build-phase1.sh

# 构建 Android full & offline Release APK 并校验离线版零 INTERNET 权限
bash ./scripts/build-android.sh
```

## 开源协议

本项目基于 [MIT License](./LICENSE) 开源。
