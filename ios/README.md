# TokiKey iOS（Phase 3 预留目录）

本目录为 **时之钥 / TokiKey** 的 iOS 原生客户端工作区（开发优先级第 3，在 Android 原生端之后）。

## 既定技术栈
- **语言与 UI**：Swift + SwiftUI（复用時の鍵色彩与排版令牌）
- **核心能力**：
  - 完全实现 [`../spec/vault-sync-spec-v1.md`](../spec/vault-sync-spec-v1.md) 规范，并通过 [`../spec/test-vectors.json`](../spec/test-vectors.json) 全部测试向量
  - CryptoKit + Argon2 绑定实现可选端到端加密
  - AVFoundation / VisionKit 扫码、Face ID / Touch ID（LocalAuthentication）与系统 Keychain 保护
  - 支持通过 GitHub Actions macOS Runner 构建未签名/自签 IPA（支持 AltStore / SideStore / TrollStore）

接手开发前请先阅读 [`../docs/全平台开发计划书.md`](../docs/全平台开发计划书.md) 与 [`../docs/移动端交接指南.md`](../docs/移动端交接指南.md)。
