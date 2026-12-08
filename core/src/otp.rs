use data_encoding::BASE32_NOPAD;
use hmac::{Hmac, Mac};
use sha1::Sha1;
use sha2::{Sha256, Sha512};
use thiserror::Error;

use crate::model::{CodeSnapshot, HashAlgorithm, TokenItem, TokenType};

const STEAM_ALPHABET: &[u8; 26] = b"23456789BCDFGHJKMNPQRTVWXY";

#[derive(Debug, Error)]
pub enum OtpError {
    #[error("invalid base32 secret: {0}")]
    InvalidSecret(String),
    #[error("invalid digits: {0}")]
    InvalidDigits(u32),
    #[error("invalid period: {0}")]
    InvalidPeriod(u64),
}

pub fn normalize_base32(input: &str) -> String {
    input
        .chars()
        .filter(|c| !c.is_whitespace() && *c != '-' && *c != '=')
        .map(|c| c.to_ascii_uppercase())
        .collect()
}

pub fn decode_base32(input: &str) -> Result<Vec<u8>, OtpError> {
    let cleaned = normalize_base32(input);
    if cleaned.is_empty() {
        return Err(OtpError::InvalidSecret("empty secret".into()));
    }
    BASE32_NOPAD
        .decode(cleaned.as_bytes())
        .map_err(|e| OtpError::InvalidSecret(e.to_string()))
}

pub fn encode_base32(bytes: &[u8]) -> String {
    BASE32_NOPAD.encode(bytes)
}

fn hmac_digest(secret: &[u8], counter: u64, algo: HashAlgorithm) -> Vec<u8> {
    let msg = counter.to_be_bytes();
    match algo {
        HashAlgorithm::Sha1 => {
            let mut mac = Hmac::<Sha1>::new_from_slice(secret).expect("HMAC accepts any key size");
            mac.update(&msg);
            mac.finalize().into_bytes().to_vec()
        }
        HashAlgorithm::Sha256 => {
            let mut mac = Hmac::<Sha256>::new_from_slice(secret).expect("HMAC accepts any key size");
            mac.update(&msg);
            mac.finalize().into_bytes().to_vec()
        }
        HashAlgorithm::Sha512 => {
            let mut mac = Hmac::<Sha512>::new_from_slice(secret).expect("HMAC accepts any key size");
            mac.update(&msg);
            mac.finalize().into_bytes().to_vec()
        }
    }
}

fn dynamic_truncate(digest: &[u8]) -> u32 {
    let offset = (digest[digest.len() - 1] & 0x0f) as usize;
    ((u32::from(digest[offset] & 0x7f)) << 24)
        | ((u32::from(digest[offset + 1])) << 16)
        | ((u32::from(digest[offset + 2])) << 8)
        | u32::from(digest[offset + 3])
}

pub fn generate_hotp(
    secret_b32: &str,
    counter: u64,
    algo: HashAlgorithm,
    digits: u32,
) -> Result<String, OtpError> {
    if !(4..=10).contains(&digits) {
        return Err(OtpError::InvalidDigits(digits));
    }
    let key = decode_base32(secret_b32)?;
    let digest = hmac_digest(&key, counter, algo);
    let bin_code = dynamic_truncate(&digest) as u64;
    let modulo = 10u64.pow(digits);
    Ok(format!("{:0width$}", bin_code % modulo, width = digits as usize))
}

pub fn generate_totp(
    secret_b32: &str,
    timestamp_sec: u64,
    period: u64,
    algo: HashAlgorithm,
    digits: u32,
) -> Result<String, OtpError> {
    if period == 0 {
        return Err(OtpError::InvalidPeriod(period));
    }
    generate_hotp(secret_b32, timestamp_sec / period, algo, digits)
}

pub fn generate_steam(secret_b32: &str, timestamp_sec: u64) -> Result<String, OtpError> {
    let key = decode_base32(secret_b32)?;
    let digest = hmac_digest(&key, timestamp_sec / 30, HashAlgorithm::Sha1);
    let mut code_point = dynamic_truncate(&digest);
    let mut out = String::with_capacity(5);
    for _ in 0..5 {
        let idx = (code_point % 26) as usize;
        out.push(STEAM_ALPHABET[idx] as char);
        code_point /= 26;
    }
    Ok(out)
}

pub fn compute_snapshot(item: &TokenItem, timestamp_sec: u64) -> Result<CodeSnapshot, OtpError> {
    match item.token_type {
        TokenType::Hotp => {
            let code = generate_hotp(&item.secret, item.counter, item.algorithm, item.digits)?;
            Ok(CodeSnapshot {
                id: item.id.clone(),
                code,
                next_code: None,
                remaining_sec: 0,
                period: 0,
            })
        }
        TokenType::Steam => {
            let period = 30u64;
            let code = generate_steam(&item.secret, timestamp_sec)?;
            let next_code = generate_steam(&item.secret, timestamp_sec + period)?;
            let remaining_sec = period - (timestamp_sec % period);
            Ok(CodeSnapshot {
                id: item.id.clone(),
                code,
                next_code: Some(next_code),
                remaining_sec,
                period,
            })
        }
        TokenType::Totp => {
            let period = if item.period == 0 { 30 } else { item.period };
            let code = generate_totp(&item.secret, timestamp_sec, period, item.algorithm, item.digits)?;
            let next_code =
                generate_totp(&item.secret, timestamp_sec + period, period, item.algorithm, item.digits)?;
            let remaining_sec = period - (timestamp_sec % period);
            Ok(CodeSnapshot {
                id: item.id.clone(),
                code,
                next_code: Some(next_code),
                remaining_sec,
                period,
            })
        }
    }
}
