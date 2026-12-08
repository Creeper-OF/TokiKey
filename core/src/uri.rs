use std::collections::HashMap;
use thiserror::Error;
use url::Url;

use crate::model::{HashAlgorithm, TokenItem, TokenType};
use crate::otp::{decode_base32, normalize_base32};

#[derive(Debug, Error)]
pub enum UriError {
    #[error("invalid URI: {0}")]
    InvalidUri(String),
    #[error("unsupported scheme: expected otpauth")]
    UnsupportedScheme,
    #[error("unsupported token type: {0}")]
    UnsupportedType(String),
    #[error("missing secret parameter")]
    MissingSecret,
    #[error("invalid secret: {0}")]
    InvalidSecret(String),
}

fn percent_decode(s: &str) -> String {
    url::form_urlencoded::parse(format!("k={}", s.replace('+', "%2B")).as_bytes())
        .next()
        .map(|(_, v)| v.into_owned())
        .unwrap_or_else(|| s.to_string())
}

fn percent_encode_path_part(s: &str) -> String {
    url::form_urlencoded::byte_serialize(s.as_bytes())
        .collect::<String>()
        .replace('+', "%20")
}

pub fn parse_otpauth_uri(raw: &str, now_ms: i64) -> Result<TokenItem, UriError> {
    let url = Url::parse(raw.trim()).map_err(|e| UriError::InvalidUri(e.to_string()))?;
    if url.scheme() != "otpauth" {
        return Err(UriError::UnsupportedScheme);
    }

    let host = url.host_str().unwrap_or("").to_ascii_lowercase();
    let mut token_type = match host.as_str() {
        "totp" => TokenType::Totp,
        "hotp" => TokenType::Hotp,
        "steam" => TokenType::Steam,
        other => return Err(UriError::UnsupportedType(other.to_string())),
    };

    let params: HashMap<String, String> = url
        .query_pairs()
        .map(|(k, v)| (k.to_ascii_lowercase(), v.into_owned()))
        .collect();

    if params.get("encoder").map(|s| s.eq_ignore_ascii_case("steam")).unwrap_or(false) {
        token_type = TokenType::Steam;
    }

    let secret_raw = params.get("secret").ok_or(UriError::MissingSecret)?;
    let secret = normalize_base32(secret_raw);
    decode_base32(&secret).map_err(|e| UriError::InvalidSecret(e.to_string()))?;

    let label = percent_decode(url.path().trim_start_matches('/'));
    let (label_issuer, account) = match label.split_once(':') {
        Some((iss, acc)) => (iss.trim().to_string(), acc.trim().to_string()),
        None => (String::new(), label.trim().to_string()),
    };

    let issuer = params
        .get("issuer")
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or(label_issuer);

    let algorithm = match params
        .get("algorithm")
        .map(|s| s.to_ascii_uppercase())
        .as_deref()
    {
        Some("SHA256") => HashAlgorithm::Sha256,
        Some("SHA512") => HashAlgorithm::Sha512,
        _ => HashAlgorithm::Sha1,
    };

    let digits = if token_type == TokenType::Steam {
        5
    } else {
        params
            .get("digits")
            .and_then(|s| s.parse::<u32>().ok())
            .filter(|&d| (4..=10).contains(&d))
            .unwrap_or(6)
    };

    let period = if token_type == TokenType::Steam {
        30
    } else {
        params
            .get("period")
            .and_then(|s| s.parse::<u64>().ok())
            .filter(|&p| p > 0)
            .unwrap_or(30)
    };

    let counter = params
        .get("counter")
        .and_then(|s| s.parse::<u64>().ok())
        .unwrap_or(0);

    let mut item = TokenItem::new(issuer, account, secret, now_ms);
    item.token_type = token_type;
    item.algorithm = if token_type == TokenType::Steam {
        HashAlgorithm::Sha1
    } else {
        algorithm
    };
    item.digits = digits;
    item.period = period;
    item.counter = counter;
    Ok(item)
}

pub fn format_otpauth_uri(item: &TokenItem) -> String {
    let kind = match item.token_type {
        TokenType::Hotp => "hotp",
        TokenType::Totp | TokenType::Steam => "totp",
    };

    let label = if !item.issuer.is_empty() && !item.account.is_empty() {
        format!(
            "{}:{}",
            percent_encode_path_part(&item.issuer),
            percent_encode_path_part(&item.account)
        )
    } else if !item.account.is_empty() {
        percent_encode_path_part(&item.account)
    } else {
        percent_encode_path_part(&item.issuer)
    };

    let mut serializer = url::form_urlencoded::Serializer::new(String::new());
    serializer.append_pair("secret", &normalize_base32(&item.secret));
    if !item.issuer.is_empty() {
        serializer.append_pair("issuer", &item.issuer);
    }
    let algo_str = match item.algorithm {
        HashAlgorithm::Sha1 => "SHA1",
        HashAlgorithm::Sha256 => "SHA256",
        HashAlgorithm::Sha512 => "SHA512",
    };
    serializer.append_pair("algorithm", algo_str);
    serializer.append_pair("digits", &item.digits.to_string());
    match item.token_type {
        TokenType::Hotp => {
            serializer.append_pair("counter", &item.counter.to_string());
        }
        TokenType::Totp => {
            serializer.append_pair("period", &item.period.to_string());
        }
        TokenType::Steam => {
            serializer.append_pair("period", "30");
            serializer.append_pair("encoder", "steam");
        }
    }

    format!("otpauth://{}/{}?{}", kind, label, serializer.finish())
}
