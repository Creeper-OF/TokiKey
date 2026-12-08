use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use argon2::{Algorithm, Argon2, Params, Version};
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use rand::RngCore;
use serde::{Deserialize, Serialize};
use thiserror::Error;

use crate::model::{CipherPayload, KdfParams, SyncEnvelope, TokenItem, VaultFile};

pub const VAULT_FORMAT: &str = "tokikey-vault";
pub const VAULT_VERSION: u32 = 1;
pub const ENC_NONE: &str = "none";
pub const ENC_ARGON2_AESGCM: &str = "argon2id-aes256gcm";
const VAULT_AAD: &[u8] = b"tokikey-vault-v1";

const DEFAULT_MEMORY_KIB: u32 = 19_456;
const DEFAULT_ITERATIONS: u32 = 2;
const DEFAULT_PARALLELISM: u32 = 1;

#[derive(Debug, Error)]
pub enum CryptoError {
    #[error("kdf error: {0}")]
    Kdf(String),
    #[error("encryption failed")]
    EncryptFailed,
    #[error("decryption failed (wrong passphrase or corrupted data)")]
    DecryptFailed,
    #[error("invalid vault structure: {0}")]
    InvalidFormat(String),
    #[error("passphrase required to unlock encrypted data")]
    PassphraseRequired,
}

#[derive(Serialize, Deserialize)]
struct PlaintextVaultBody {
    items: Vec<TokenItem>,
}

#[derive(Serialize, Deserialize)]
struct SyncItemCipher {
    kdf: KdfParams,
    nonce_b64: String,
    ciphertext_b64: String,
}

pub fn derive_key(passphrase: &str, kdf: &KdfParams) -> Result<[u8; 32], CryptoError> {
    let salt = STANDARD
        .decode(&kdf.salt_b64)
        .map_err(|e| CryptoError::InvalidFormat(format!("bad salt base64: {e}")))?;
    let params = Params::new(kdf.memory_kib, kdf.iterations, kdf.parallelism, Some(32))
        .map_err(|e| CryptoError::Kdf(e.to_string()))?;
    let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
    let mut key = [0u8; 32];
    argon2
        .hash_password_into(passphrase.as_bytes(), &salt, &mut key)
        .map_err(|e| CryptoError::Kdf(e.to_string()))?;
    Ok(key)
}

pub fn default_kdf_params() -> KdfParams {
    let mut salt = [0u8; 16];
    rand::thread_rng().fill_bytes(&mut salt);
    KdfParams {
        algorithm: "argon2id".to_string(),
        salt_b64: STANDARD.encode(salt),
        memory_kib: DEFAULT_MEMORY_KIB,
        iterations: DEFAULT_ITERATIONS,
        parallelism: DEFAULT_PARALLELISM,
    }
}

pub fn make_plaintext_vault(items: Vec<TokenItem>, now_ms: i64) -> VaultFile {
    VaultFile {
        format: VAULT_FORMAT.to_string(),
        version: VAULT_VERSION,
        encryption: ENC_NONE.to_string(),
        updated_at_ms: now_ms,
        items: Some(items),
        kdf: None,
        cipher: None,
    }
}

pub fn make_encrypted_vault(
    items: Vec<TokenItem>,
    passphrase: &str,
    now_ms: i64,
) -> Result<VaultFile, CryptoError> {
    if passphrase.is_empty() {
        return Err(CryptoError::PassphraseRequired);
    }
    let kdf = default_kdf_params();
    let key = derive_key(passphrase, &kdf)?;
    let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| CryptoError::EncryptFailed)?;

    let mut nonce_bytes = [0u8; 12];
    rand::thread_rng().fill_bytes(&mut nonce_bytes);
    let nonce = Nonce::from_slice(&nonce_bytes);

    let plaintext = serde_json::to_vec(&PlaintextVaultBody { items })
        .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
    let ciphertext = cipher
        .encrypt(nonce, Payload { msg: &plaintext, aad: VAULT_AAD })
        .map_err(|_| CryptoError::EncryptFailed)?;

    Ok(VaultFile {
        format: VAULT_FORMAT.to_string(),
        version: VAULT_VERSION,
        encryption: ENC_ARGON2_AESGCM.to_string(),
        updated_at_ms: now_ms,
        items: None,
        kdf: Some(kdf),
        cipher: Some(CipherPayload {
            algorithm: "aes-256-gcm".to_string(),
            nonce_b64: STANDARD.encode(nonce_bytes),
            ciphertext_b64: STANDARD.encode(ciphertext),
        }),
    })
}

pub fn open_vault(vault: &VaultFile, passphrase: Option<&str>) -> Result<Vec<TokenItem>, CryptoError> {
    if vault.format != VAULT_FORMAT || vault.version != VAULT_VERSION {
        return Err(CryptoError::InvalidFormat("unsupported vault format or version".into()));
    }
    match vault.encryption.as_str() {
        ENC_NONE => Ok(vault.items.clone().unwrap_or_default()),
        ENC_ARGON2_AESGCM => {
            let pass = passphrase.filter(|s| !s.is_empty()).ok_or(CryptoError::PassphraseRequired)?;
            let kdf = vault.kdf.as_ref().ok_or_else(|| CryptoError::InvalidFormat("missing kdf".into()))?;
            let cp = vault.cipher.as_ref().ok_or_else(|| CryptoError::InvalidFormat("missing cipher".into()))?;
            let key = derive_key(pass, kdf)?;
            let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| CryptoError::DecryptFailed)?;
            let nonce_bytes = STANDARD
                .decode(&cp.nonce_b64)
                .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
            let ct_bytes = STANDARD
                .decode(&cp.ciphertext_b64)
                .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
            let plaintext = cipher
                .decrypt(
                    Nonce::from_slice(&nonce_bytes),
                    Payload { msg: &ct_bytes, aad: VAULT_AAD },
                )
                .map_err(|_| CryptoError::DecryptFailed)?;
            let body: PlaintextVaultBody = serde_json::from_slice(&plaintext)
                .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
            Ok(body.items)
        }
        other => Err(CryptoError::InvalidFormat(format!("unknown encryption mode: {other}"))),
    }
}

pub fn seal_sync_item_plain(item: &TokenItem) -> Result<SyncEnvelope, CryptoError> {
    let payload = serde_json::to_string(item).map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
    Ok(SyncEnvelope {
        id: item.id.clone(),
        updated_at_ms: item.updated_at_ms,
        deleted: item.deleted,
        mode: "plain".to_string(),
        payload,
        server_rev: 0,
    })
}

pub fn seal_sync_item_e2ee(
    item: &TokenItem,
    kdf: &KdfParams,
    derived_key: &[u8; 32],
) -> Result<SyncEnvelope, CryptoError> {
    let cipher = Aes256Gcm::new_from_slice(derived_key).map_err(|_| CryptoError::EncryptFailed)?;
    let mut nonce_bytes = [0u8; 12];
    rand::thread_rng().fill_bytes(&mut nonce_bytes);
    let aad = format!("tokikey-sync-item-v1:{}", item.id);
    let plaintext = serde_json::to_vec(item).map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
    let ct = cipher
        .encrypt(
            Nonce::from_slice(&nonce_bytes),
            Payload { msg: &plaintext, aad: aad.as_bytes() },
        )
        .map_err(|_| CryptoError::EncryptFailed)?;
    let wrapped = SyncItemCipher {
        kdf: kdf.clone(),
        nonce_b64: STANDARD.encode(nonce_bytes),
        ciphertext_b64: STANDARD.encode(ct),
    };
    let payload = serde_json::to_string(&wrapped).map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
    Ok(SyncEnvelope {
        id: item.id.clone(),
        updated_at_ms: item.updated_at_ms,
        deleted: item.deleted,
        mode: "e2ee".to_string(),
        payload,
        server_rev: 0,
    })
}

pub fn open_sync_item(env: &SyncEnvelope, passphrase: Option<&str>) -> Result<TokenItem, CryptoError> {
    match env.mode.as_str() {
        "plain" => serde_json::from_str(&env.payload)
            .map_err(|e| CryptoError::InvalidFormat(e.to_string())),
        "e2ee" => {
            let pass = passphrase.filter(|s| !s.is_empty()).ok_or(CryptoError::PassphraseRequired)?;
            let wrapped: SyncItemCipher = serde_json::from_str(&env.payload)
                .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
            let key = derive_key(pass, &wrapped.kdf)?;
            let cipher = Aes256Gcm::new_from_slice(&key).map_err(|_| CryptoError::DecryptFailed)?;
            let nonce_bytes = STANDARD
                .decode(&wrapped.nonce_b64)
                .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
            let ct_bytes = STANDARD
                .decode(&wrapped.ciphertext_b64)
                .map_err(|e| CryptoError::InvalidFormat(e.to_string()))?;
            let aad = format!("tokikey-sync-item-v1:{}", env.id);
            let plaintext = cipher
                .decrypt(
                    Nonce::from_slice(&nonce_bytes),
                    Payload { msg: &ct_bytes, aad: aad.as_bytes() },
                )
                .map_err(|_| CryptoError::DecryptFailed)?;
            serde_json::from_slice(&plaintext).map_err(|e| CryptoError::InvalidFormat(e.to_string()))
        }
        other => Err(CryptoError::InvalidFormat(format!("unknown sync mode: {other}"))),
    }
}
