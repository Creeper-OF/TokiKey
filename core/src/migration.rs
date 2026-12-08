use base64::engine::general_purpose::{STANDARD, STANDARD_NO_PAD, URL_SAFE, URL_SAFE_NO_PAD};
use base64::Engine;
use thiserror::Error;
use url::Url;

use crate::model::{HashAlgorithm, TokenItem, TokenType};
use crate::otp::{decode_base32, encode_base32};

#[derive(Debug, Error)]
pub enum MigrationError {
    #[error("invalid migration URI: {0}")]
    InvalidUri(String),
    #[error("missing data parameter")]
    MissingData,
    #[error("invalid base64 payload: {0}")]
    InvalidBase64(String),
    #[error("malformed protobuf wire data: {0}")]
    MalformedProtobuf(String),
}

fn read_varint(buf: &[u8], pos: &mut usize) -> Result<u64, MigrationError> {
    let mut result = 0u64;
    let mut shift = 0u32;
    loop {
        if *pos >= buf.len() {
            return Err(MigrationError::MalformedProtobuf("unexpected EOF in varint".into()));
        }
        let b = buf[*pos];
        *pos += 1;
        result |= u64::from(b & 0x7f) << shift;
        if (b & 0x80) == 0 {
            return Ok(result);
        }
        shift += 7;
        if shift >= 64 {
            return Err(MigrationError::MalformedProtobuf("varint overflow".into()));
        }
    }
}

fn write_varint(out: &mut Vec<u8>, mut v: u64) {
    loop {
        let mut b = (v & 0x7f) as u8;
        v >>= 7;
        if v != 0 {
            b |= 0x80;
        }
        out.push(b);
        if v == 0 {
            break;
        }
    }
}

fn write_bytes_field(out: &mut Vec<u8>, field_num: u64, data: &[u8]) {
    if data.is_empty() {
        return;
    }
    write_varint(out, (field_num << 3) | 2);
    write_varint(out, data.len() as u64);
    out.extend_from_slice(data);
}

fn write_varint_field(out: &mut Vec<u8>, field_num: u64, val: u64) {
    if val == 0 {
        return;
    }
    write_varint(out, field_num << 3);
    write_varint(out, val);
}

fn read_len_delimited<'a>(buf: &'a [u8], pos: &mut usize) -> Result<&'a [u8], MigrationError> {
    let len = read_varint(buf, pos)? as usize;
    if *pos + len > buf.len() {
        return Err(MigrationError::MalformedProtobuf("length exceeds buffer".into()));
    }
    let slice = &buf[*pos..*pos + len];
    *pos += len;
    Ok(slice)
}

fn skip_field(buf: &[u8], pos: &mut usize, wire_type: u64) -> Result<(), MigrationError> {
    match wire_type {
        0 => {
            read_varint(buf, pos)?;
            Ok(())
        }
        1 => {
            if *pos + 8 > buf.len() {
                return Err(MigrationError::MalformedProtobuf("EOF skipping 64-bit".into()));
            }
            *pos += 8;
            Ok(())
        }
        2 => {
            read_len_delimited(buf, pos)?;
            Ok(())
        }
        5 => {
            if *pos + 4 > buf.len() {
                return Err(MigrationError::MalformedProtobuf("EOF skipping 32-bit".into()));
            }
            *pos += 4;
            Ok(())
        }
        _ => Err(MigrationError::MalformedProtobuf(format!("unknown wire type {wire_type}"))),
    }
}

fn decode_otp_param(buf: &[u8], now_ms: i64) -> Result<TokenItem, MigrationError> {
    let mut pos = 0;
    let mut secret_bytes: Vec<u8> = Vec::new();
    let mut name = String::new();
    let mut issuer = String::new();
    let mut algorithm = HashAlgorithm::Sha1;
    let mut digits = 6u32;
    let mut token_type = TokenType::Totp;
    let mut counter = 0u64;

    while pos < buf.len() {
        let tag = read_varint(buf, &mut pos)?;
        let field = tag >> 3;
        let wire = tag & 7;
        match (field, wire) {
            (1, 2) => secret_bytes = read_len_delimited(buf, &mut pos)?.to_vec(),
            (2, 2) => name = String::from_utf8_lossy(read_len_delimited(buf, &mut pos)?).into_owned(),
            (3, 2) => issuer = String::from_utf8_lossy(read_len_delimited(buf, &mut pos)?).into_owned(),
            (4, 0) => {
                algorithm = match read_varint(buf, &mut pos)? {
                    2 => HashAlgorithm::Sha256,
                    3 => HashAlgorithm::Sha512,
                    _ => HashAlgorithm::Sha1,
                };
            }
            (5, 0) => {
                digits = match read_varint(buf, &mut pos)? {
                    2 => 8,
                    _ => 6,
                };
            }
            (6, 0) => {
                token_type = match read_varint(buf, &mut pos)? {
                    1 => TokenType::Hotp,
                    _ => TokenType::Totp,
                };
            }
            (7, 0) => counter = read_varint(buf, &mut pos)?,
            _ => skip_field(buf, &mut pos, wire)?,
        }
    }

    if secret_bytes.is_empty() {
        return Err(MigrationError::MalformedProtobuf("empty secret in migration entry".into()));
    }
    let (parsed_issuer, account) = match name.split_once(':') {
        Some((iss, acc)) if issuer.is_empty() => (iss.trim().to_string(), acc.trim().to_string()),
        Some((_, acc)) => (issuer, acc.trim().to_string()),
        None => (issuer, name.trim().to_string()),
    };

    let mut item = TokenItem::new(parsed_issuer, account, encode_base32(&secret_bytes), now_ms);
    item.token_type = token_type;
    item.algorithm = algorithm;
    item.digits = digits;
    item.counter = counter;
    Ok(item)
}

fn decode_b64_flexible(raw: &str) -> Result<Vec<u8>, MigrationError> {
    let cleaned: String = raw.chars().filter(|c| !c.is_whitespace()).collect();
    STANDARD
        .decode(&cleaned)
        .or_else(|_| STANDARD_NO_PAD.decode(&cleaned))
        .or_else(|_| URL_SAFE.decode(&cleaned))
        .or_else(|_| URL_SAFE_NO_PAD.decode(&cleaned))
        .map_err(|e| MigrationError::InvalidBase64(e.to_string()))
}

pub fn parse_google_migration_uri(uri: &str, now_ms: i64) -> Result<Vec<TokenItem>, MigrationError> {
    let parsed = Url::parse(uri.trim()).map_err(|e| MigrationError::InvalidUri(e.to_string()))?;
    if parsed.scheme() != "otpauth-migration" {
        return Err(MigrationError::InvalidUri("expected otpauth-migration scheme".into()));
    }
    let data = parsed
        .query_pairs()
        .find(|(k, _)| k == "data")
        .map(|(_, v)| v.into_owned())
        .ok_or(MigrationError::MissingData)?;

    let bytes = decode_b64_flexible(&data)?;
    let mut pos = 0;
    let mut items = Vec::new();
    while pos < bytes.len() {
        let tag = read_varint(&bytes, &mut pos)?;
        let field = tag >> 3;
        let wire = tag & 7;
        if field == 1 && wire == 2 {
            let entry = read_len_delimited(&bytes, &mut pos)?;
            items.push(decode_otp_param(entry, now_ms)?);
        } else {
            skip_field(&bytes, &mut pos, wire)?;
        }
    }
    Ok(items)
}

pub fn export_google_migration_uris(items: &[TokenItem], batch_size: usize) -> Vec<String> {
    let active: Vec<&TokenItem> = items
        .iter()
        .filter(|i| !i.deleted && i.token_type != TokenType::Steam)
        .collect();
    if active.is_empty() {
        return Vec::new();
    }
    let chunk_len = batch_size.max(1);
    let total_batches = (active.len() + chunk_len - 1) / chunk_len;
    let mut uris = Vec::with_capacity(total_batches);

    for (batch_idx, chunk) in active.chunks(chunk_len).enumerate() {
        let mut payload = Vec::new();
        for item in chunk {
            let Ok(secret) = decode_base32(&item.secret) else {
                continue;
            };
            let mut param = Vec::new();
            write_bytes_field(&mut param, 1, &secret);
            let label = if !item.issuer.is_empty() && !item.account.is_empty() {
                format!("{}:{}", item.issuer, item.account)
            } else if !item.account.is_empty() {
                item.account.clone()
            } else {
                item.issuer.clone()
            };
            write_bytes_field(&mut param, 2, label.as_bytes());
            write_bytes_field(&mut param, 3, item.issuer.as_bytes());
            let algo_id = match item.algorithm {
                HashAlgorithm::Sha1 => 1,
                HashAlgorithm::Sha256 => 2,
                HashAlgorithm::Sha512 => 3,
            };
            write_varint_field(&mut param, 4, algo_id);
            write_varint_field(&mut param, 5, if item.digits == 8 { 2 } else { 1 });
            write_varint_field(&mut param, 6, if item.token_type == TokenType::Hotp { 1 } else { 2 });
            write_varint_field(&mut param, 7, item.counter);
            write_bytes_field(&mut payload, 1, &param);
        }
        write_varint_field(&mut payload, 2, 1); // version = 1
        write_varint_field(&mut payload, 3, total_batches as u64);
        write_varint_field(&mut payload, 4, batch_idx as u64);
        write_varint_field(&mut payload, 5, 1);

        let b64 = STANDARD.encode(&payload);
        let encoded: String = url::form_urlencoded::byte_serialize(b64.as_bytes()).collect();
        uris.push(format!("otpauth-migration://offline?data={encoded}"));
    }
    uris
}
