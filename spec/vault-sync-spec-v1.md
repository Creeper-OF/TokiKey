# TokiKey Vault & Sync Protocol Specification v1

> 本规范是 **时之钥 / TokiKey** 跨平台（PC / Android / iOS / Self-Hosted Server）的**唯一权威数据契约**。

---

## 1. 令牌条目模型 (`TokenItem`)

每条令牌的逻辑明文 JSON 结构如下：

```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "issuer": "GitHub",
  "account": "alice@example.com",
  "secret": "JBSWY3DPEHPK3PXP",
  "token_type": "totp",
  "algorithm": "SHA1",
  "digits": 6,
  "period": 30,
  "counter": 0,
  "group": "开发",
  "icon": "github",
  "color": "#6366F1",
  "pinned": false,
  "note": "",
  "created_at_ms": 1733580000000,
  "updated_at_ms": 1733580000000,
  "deleted": false
}
```

### 字段约定
- `id`：UUID v4 字符串，全局唯一，跨设备永久不变。
- `secret`：标准化后的大写无空格 Base32 字符串（无 `=` 填充亦可解析；输出建议去空格大写）。
- `token_type`：`"totp"` | `"hotp"` | `"steam"`。
  - `"steam"` 固定使用 `HMAC-SHA1`、`digits=5`、`period=30`，字母表为 `23456789BCDFGHJKMNPQRTVWXY`（长度 26）。
- `algorithm`：`"SHA1"` | `"SHA256"` | `"SHA512"`。
- `digits`：通常 `6` 或 `8`（Steam 为 `5`）。
- `period`：秒数，默认 `30`（HOTP 忽略）。
- `counter`：无符号 64 位整数，HOTP 每次生成/递增时更新并刷新 `updated_at_ms`。
- `deleted`：软删除标志（Tombstone 墓碑），供多端同步感知删除。

---

## 2. 本地与导出保管库文件格式 (`.tokivault` / JSON)

为贯彻 **「是否加密由用户自选，绝不捆绑」** 原则，Vault 文件同时支持两种 `encryption` 模式：

### 2.1 免密明文模式 (`encryption: "none"`)
```json
{
  "format": "tokikey-vault",
  "version": 1,
  "encryption": "none",
  "updated_at_ms": 1733580000000,
  "items": [ /* TokenItem[] */ ]
}
```

### 2.2 主密码加密模式 (`encryption: "argon2id-aes256gcm"`)
```json
{
  "format": "tokikey-vault",
  "version": 1,
  "encryption": "argon2id-aes256gcm",
  "updated_at_ms": 1733580000000,
  "kdf": {
    "algorithm": "argon2id",
    "salt_b64": "<16-byte random salt, standard base64>",
    "memory_kib": 19456,
    "iterations": 2,
    "parallelism": 1
  },
  "cipher": {
    "algorithm": "aes-256-gcm",
    "nonce_b64": "<12-byte random nonce, standard base64>",
    "ciphertext_b64": "<AES-256-GCM ciphertext||tag, standard base64>"
  }
}
```
- 加密明文体为 UTF-8 JSON：`{ "items": [ ...TokenItem[] ] }`。
- AAD（Associated Authenticated Data）固定为 ASCII 字符串 `"tokikey-vault-v1"`。
- 派生密钥长度固定为 `32` 字节（256 bit）。

---

## 3. 导入导出兼容格式

1. **`otpauth://` URI 列表（纯文本，每行一条）**：
   - `otpauth://totp/{issuer}:{account}?secret=...&issuer=...&algorithm=SHA1&digits=6&period=30`
   - `otpauth://hotp/{issuer}:{account}?secret=...&issuer=...&counter=0`
   - Steam 兼容扩展：`otpauth://totp/{issuer}:{account}?secret=...&issuer=Steam&encoder=steam` 或 `otpauth://steam/...`。
2. **Google Authenticator 迁移协议（`otpauth-migration://offline?data=<base64>`）**：
   - Protobuf `MigrationPayload`（字段 1 `otp_parameters`、字段 2 `version=1`、字段 3 `batch_size`、字段 4 `batch_index`、字段 5 `batch_id`）。
   - 支持单批/多批导入与导出，绝不限制导出。
3. **明文 JSON / 加密 `.tokivault` 文件**：完全按第 2 节格式读写。

---

## 4. 自建轻量同步服务端 HTTP API v1

服务端地址完全由用户在客户端自行配置（如 `https://auth-sync.example.com` 或 `http://192.168.1.10:18720`）。

### 4.1 鉴权与空间隔离
- 请求头：`Authorization: Bearer <sync_token>`
- 路径空间：`space` 为用户自定义的同步空间 ID（正则 `^[a-zA-Z0-9_-]{3,64}$`），同一服务端可安全隔离多个家庭成员或测试空间。
- 服务端**不保存**用户主密码；对于 `mode="e2ee"` 的同步载荷，服务端仅盲存密文与元数据。

### 4.2 接口清单

| 方法与路径 | 说明 |
| :--- | :--- |
| `GET /api/v1/health` | 健康检查，返回 `{ "ok": true, "service": "tokikey-server", "version": "1.5.0" }` |
| `GET /api/v1/time` | 返回服务端标准 UTC 时间 `{ "unix_ms": 1733580000000 }`，供客户端检测时钟漂移 |
| `GET /api/v1/spaces/{space}/items?since={rev}` | 拉取 `server_rev > since` 的所有同步记录（增量拉取） |
| `POST /api/v1/spaces/{space}/sync` | 批量推送本地变更并拉回远端增量（单次往返完成双向同步） |

### 4.3 条目级同步载荷 (`SyncEnvelope`)
```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "updated_at_ms": 1733580000000,
  "deleted": false,
  "mode": "e2ee",
  "payload": "<若 mode=e2ee 则为单条目加密 JSON 字符串；若 mode=plain 则为 TokenItem JSON>",
  "server_rev": 12
}
```
- **条目级 E2EE**：当 `mode == "e2ee"` 时，`payload` 为 JSON：
  `{ "kdf": { ... }, "nonce_b64": "...", "ciphertext_b64": "..." }`，AAD 固定为 `"tokikey-sync-item-v1:" + id`。
  （为减少批量解密耗时，同一空间可共享一个 `salt_b64` 并按 `sync_passphrase` 缓存本次会话派生的 32 字节密钥，每条独立随机 12 字节 `nonce_b64`。）
- **冲突合并规则（Deterministic LWW）**：
  - 按 `id` 匹配；比较 `updated_at_ms`，较大者胜出；
  - 若 `updated_at_ms` 完全相同，按 `deleted=true` 优先于 `false`，再按 `payload` 字典序较大者胜出，确保所有端最终收敛到完全一致的状态。
