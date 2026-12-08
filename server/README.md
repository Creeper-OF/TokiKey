# TokiKey 自建同步服务端 (`tokikey-server`)

零 CGO、单文件静态 Go 服务端，内嵌 Blink 风格 Web 控制台，支持 Linux / Windows / Docker / 飞牛与群晖 NAS 一键部署。

## 核心能力
- **首次访问初始化超级管理员**：首次部署打开 `http://<你的IP>:18720/`，第一个访问者自定超管账号密码并自动生成默认空间 `personal`（已有旧版 `tokikey-server.json` 启动时自动无损迁移）。
- **多用户邀请制兼容（v1.2.0）**：超级管理员可在 Web 控制台「用户与邀请管理」页签生成一次性邀请链接（支持自定义备注与 24h / 7天 / 30天 / 永不过期，支持随时撤销）；好友打开邀请链接自助注册后自动获得独立隔离的个人空间 `u_<用户名>`，彼此完全不可见、不可互相读写或删除；超管支持一键禁用/启用、重置密码或删除用户及名下空间。
- **多空间隔离 & 双鉴权自选**：每个空间拥有独立访问密钥（`Bearer Token`，支持一键轮换），也支持用归属用户账号或空间独立账号密码（`Basic Auth`）同步，空间卡片支持一键删除。
- **双端口原生 HTTPS + NAS 证书自动热重载（v1.3.0）**：在保留 HTTP `:18720` 与飞牛桌面 `app.sock` 永不中断的前提下，新增独立 HTTPS 监听端口（默认 `:18721`，支持在 Web 控制台「HTTPS 与站点」免重启开关与改端口）；支持**从 NAS 本地目录浏览点选证书/私钥**（自动监测磁盘文件修改时间，配合计划任务更新证书实现零重启自动续签）或**直接上传/粘贴 PEM 证书**，实时展示证书 SAN 域名与剩余有效期；支持配置全局**对外访问地址（Public URL）**，全站同步地址、配对二维码与好友邀请链接自动统一采用该地址。
- **明文 / 端到端加密完全由客户端自选**：服务端同时兼容 `plain` 与 `e2ee` 两种同步模式，端到端加密口令永不上传服务端。
- **一键扫码配对**：Web 控制台直接生成 `tokikey-sync://pair?...` 配对二维码与链接，手机/PC 扫一下免手敲密钥。
- **防爆破限流 + 自动滚动快照 + 一键回滚**：每 IP 鉴权失败达 15 次自动限流 5 分钟（HTTP 429）；每次变更自动滚动保存最近 30 份历史快照与 `.bak` 容灾，误删令牌可在 Web 端一键回滚并下发各端。

## 部署方式

### 1. 直接运行单文件（Linux / Windows / NAS）
```bash
./tokikey-server-linux-amd64 -addr :18720 -data ./tokikey-server.json
# 然后浏览器打开 http://<服务器IP>:18720/ 完成首次超级管理员初始化
```

### 2. Docker Compose 一键启动
```bash
cd server/deploy
docker compose up -d --build
```

### 3. 飞牛 fnOS 一键安装包（`.fpk`）
- 在飞牛应用中心点击「手动安装」，直接上传 [`releases/server/tokikey-fnos-1.5.0-x86.fpk`](../releases/server/tokikey-fnos-1.5.0-x86.fpk)（ARM 设备选 `tokikey-fnos-1.5.0-arm.fpk`）。
- 安装后**同时支持三种访问方式**：
  1. 在飞牛桌面点击「时之钥」图标，直接以桌面内嵌应用窗口打开（通过 `app.sock` + `/app/tokikey/` 网关，浅/深双主题自适应）；
  2. 内网直接通过 `http://<飞牛IP>:18720/` 访问；
  3. 在 Web 控制台「HTTPS 与站点」启用独立 HTTPS 端口（默认 `:18721`）并指向 NAS SSL 证书目录后，外网可通过四层端口转发（如宝塔端口转发）或直连 `https://<你的域名>:<端口>/` 访问。

### 4. Linux systemd 常驻 + HTTPS 反代
参考 [`deploy/tokikey-server.service`](./deploy/tokikey-server.service)、[`deploy/Caddyfile.example`](./deploy/Caddyfile.example) 与 [`deploy/nginx.conf.example`](./deploy/nginx.conf.example)。
