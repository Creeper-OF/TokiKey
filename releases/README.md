# 发布产物目录

本目录用于本地存放构建脚本产出的独立便携程序（已被 `.gitignore` 忽略，正式发行包请前往 GitHub Releases 下载）：

- `desktop/tokikey-desktop.exe` + `desktop/WebView2Loader.dll`（打包为 `tokikey-desktop-windows-x64-v1.5.0.zip`）—— Windows x64 原生桌面端（Tauri v2，两者放在同一目录双击 `tokikey-desktop.exe` 即用；同目录新建空文件 `portable.flag` 可启用便携数据模式）
- `android/tokikey-android-full-v1.5.1.apk` —— Android 原生完整版（支持手机/平板自适应、离线品牌头像自动匹配、自建同步服务端与 GitHub/镜像站检查更新）
- `android/tokikey-android-offline-v1.5.1.apk` —— Android 原生纯离线版（Manifest 无 `INTERNET` 权限，系统级零联网，含同款离线品牌头像自动匹配）
- `server/tokikey-fnos-1.5.0-x86.fpk` / `server/tokikey-fnos-1.5.0-arm.fpk` —— 飞牛 fnOS 一键安装包
- `server/tokikey-server-linux-amd64` —— Linux x64 静态单文件同步服务端
- `server/tokikey-server-linux-arm64` —— Linux ARM64 静态单文件同步服务端（树莓派 / ARM NAS）
- `server/tokikey-server-windows-amd64.exe` —— Windows x64 单文件同步服务端
