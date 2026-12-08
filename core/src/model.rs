use serde::{Deserialize, Serialize};
use uuid::Uuid;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum TokenType {
    Totp,
    Hotp,
    Steam,
}

impl Default for TokenType {
    fn default() -> Self {
        Self::Totp
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum HashAlgorithm {
    Sha1,
    Sha256,
    Sha512,
}

impl Default for HashAlgorithm {
    fn default() -> Self {
        Self::Sha1
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TokenItem {
    pub id: String,
    #[serde(default)]
    pub issuer: String,
    #[serde(default)]
    pub account: String,
    pub secret: String,
    #[serde(default)]
    pub token_type: TokenType,
    #[serde(default)]
    pub algorithm: HashAlgorithm,
    #[serde(default = "default_digits")]
    pub digits: u32,
    #[serde(default = "default_period")]
    pub period: u64,
    #[serde(default)]
    pub counter: u64,
    #[serde(default)]
    pub group: String,
    #[serde(default)]
    pub icon: String,
    #[serde(default)]
    pub color: String,
    #[serde(default)]
    pub pinned: bool,
    #[serde(default)]
    pub note: String,
    #[serde(default)]
    pub created_at_ms: i64,
    #[serde(default)]
    pub updated_at_ms: i64,
    #[serde(default)]
    pub deleted: bool,
}

fn default_digits() -> u32 {
    6
}

fn default_period() -> u64 {
    30
}

impl TokenItem {
    pub fn new(issuer: String, account: String, secret: String, now_ms: i64) -> Self {
        Self {
            id: Uuid::new_v4().to_string(),
            issuer,
            account,
            secret,
            token_type: TokenType::Totp,
            algorithm: HashAlgorithm::Sha1,
            digits: 6,
            period: 30,
            counter: 0,
            group: String::new(),
            icon: String::new(),
            color: String::new(),
            pinned: false,
            note: String::new(),
            created_at_ms: now_ms,
            updated_at_ms: now_ms,
            deleted: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CodeSnapshot {
    pub id: String,
    pub code: String,
    pub next_code: Option<String>,
    pub remaining_sec: u64,
    pub period: u64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct KdfParams {
    pub algorithm: String,
    pub salt_b64: String,
    pub memory_kib: u32,
    pub iterations: u32,
    pub parallelism: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CipherPayload {
    pub algorithm: String,
    pub nonce_b64: String,
    pub ciphertext_b64: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VaultFile {
    pub format: String,
    pub version: u32,
    pub encryption: String, // "none" | "argon2id-aes256gcm"
    pub updated_at_ms: i64,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub items: Option<Vec<TokenItem>>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub kdf: Option<KdfParams>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub cipher: Option<CipherPayload>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncEnvelope {
    pub id: String,
    pub updated_at_ms: i64,
    pub deleted: bool,
    pub mode: String, // "e2ee" | "plain"
    pub payload: String,
    #[serde(default)]
    pub server_rev: i64,
}
