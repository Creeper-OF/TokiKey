use std::collections::HashMap;

use sha2::{Digest, Sha256};

use crate::model::{HashAlgorithm, TokenItem, TokenType};

pub fn normalize_secret(raw: &str) -> String {
    raw.chars()
        .filter(|c| !c.is_whitespace() && *c != '-' && *c != '=')
        .map(|c| c.to_ascii_uppercase())
        .collect()
}

pub fn content_fingerprint(item: &TokenItem) -> String {
    let tt = match item.token_type {
        TokenType::Totp => "totp",
        TokenType::Hotp => "hotp",
        TokenType::Steam => "steam",
    };
    let alg = match item.algorithm {
        HashAlgorithm::Sha1 => "SHA1",
        HashAlgorithm::Sha256 => "SHA256",
        HashAlgorithm::Sha512 => "SHA512",
    };
    format!(
        "{}|{}|{}|{}|{}",
        tt,
        normalize_secret(&item.secret),
        alg,
        item.digits,
        item.period
    )
}

/// Stable fingerprint of a token's complete synced state to detect real local edits
/// so unchanged vaults perform zero upload/download traffic.
pub fn item_state_fingerprint(item: &TokenItem) -> String {
    let mut h = Sha256::new();
    let ser = serde_json::to_string(item).unwrap_or_default();
    h.update(ser.as_bytes());
    let digest = h.finalize();
    format!("{}:{}:{:x}", item.updated_at_ms, item.deleted, digest)
}

pub fn token_display_label(item: &TokenItem) -> String {
    let iss = item.issuer.trim();
    let acc = item.account.trim();
    if !iss.is_empty() && !acc.is_empty() {
        format!("{iss}({acc})")
    } else if !iss.is_empty() {
        iss.to_string()
    } else if !acc.is_empty() {
        acc.to_string()
    } else {
        item.id.chars().take(8).collect()
    }
}

/// Deterministic LWW merge aligned with spec/vault-sync-spec-v1.md §4.3.
pub fn should_replace_item(existing: &TokenItem, incoming: &TokenItem) -> bool {
    if existing == incoming {
        return false;
    }
    if incoming.updated_at_ms != existing.updated_at_ms {
        return incoming.updated_at_ms > existing.updated_at_ms;
    }
    if incoming.deleted != existing.deleted {
        return incoming.deleted && !existing.deleted;
    }
    let inc_s = serde_json::to_string(incoming).unwrap_or_default();
    let cur_s = serde_json::to_string(existing).unwrap_or_default();
    inc_s > cur_s
}

pub fn merge_items(local: &[TokenItem], remote: &[TokenItem]) -> Vec<TokenItem> {
    let mut by_id: HashMap<String, TokenItem> = HashMap::with_capacity(local.len() + remote.len());
    for item in local {
        by_id.insert(item.id.clone(), item.clone());
    }
    for item in remote {
        match by_id.get(&item.id) {
            Some(existing) if !should_replace_item(existing, item) => {}
            _ => {
                by_id.insert(item.id.clone(), item.clone());
            }
        }
    }
    sort_items(by_id.into_values().collect())
}

fn richness_score(item: &TokenItem) -> u8 {
    let mut score = 0u8;
    if item.pinned {
        score += 4;
    }
    if !item.icon.trim().is_empty() {
        score += 2;
    }
    if !item.note.trim().is_empty() {
        score += 1;
    }
    if !item.issuer.trim().is_empty() {
        score += 1;
    }
    score
}

fn is_better_winner(candidate: &TokenItem, current: &TokenItem) -> bool {
    let c_rich = richness_score(candidate);
    let cur_rich = richness_score(current);
    if c_rich != cur_rich {
        return c_rich > cur_rich;
    }
    if candidate.updated_at_ms != current.updated_at_ms {
        return candidate.updated_at_ms > current.updated_at_ms;
    }
    candidate.id < current.id
}

/// Deterministic content-level deduplication across devices.
/// Redundant active UUIDs with the same OTP secret & parameters are soft-deleted using
/// a deterministic timestamp `max(winner.updated_at_ms, loser.updated_at_ms) + 1` (never wall clock)
/// so concurrent dedup on multiple devices converges identically with zero ping-pong storms.
pub fn dedup_items(items: &[TokenItem]) -> (Vec<TokenItem>, Vec<String>) {
    let mut out: Vec<TokenItem> = items.to_vec();
    let mut groups: HashMap<String, Vec<usize>> = HashMap::new();
    for (idx, it) in out.iter().enumerate() {
        if !it.deleted && !normalize_secret(&it.secret).is_empty() {
            groups.entry(content_fingerprint(it)).or_default().push(idx);
        }
    }

    let mut deduped_labels = Vec::new();
    for (_, indices) in groups {
        if indices.len() <= 1 {
            continue;
        }
        let mut winner_idx = indices[0];
        for &idx in &indices[1..] {
            if is_better_winner(&out[idx], &out[winner_idx]) {
                winner_idx = idx;
            }
        }
        let winner_ts = out[winner_idx].updated_at_ms;
        for &idx in &indices {
            if idx == winner_idx {
                continue;
            }
            let loser = &mut out[idx];
            loser.deleted = true;
            loser.updated_at_ms = winner_ts.max(loser.updated_at_ms) + 1;
            deduped_labels.push(token_display_label(loser));
        }
    }

    (sort_items(out), deduped_labels)
}

pub fn merge_and_dedup(local: &[TokenItem], remote: &[TokenItem]) -> (Vec<TokenItem>, Vec<String>) {
    let merged = merge_items(local, remote);
    dedup_items(&merged)
}

fn sort_items(mut items: Vec<TokenItem>) -> Vec<TokenItem> {
    items.sort_by(|a, b| {
        b.pinned
            .cmp(&a.pinned)
            .then_with(|| a.issuer.to_lowercase().cmp(&b.issuer.to_lowercase()))
            .then_with(|| a.account.to_lowercase().cmp(&b.account.to_lowercase()))
            .then_with(|| a.id.cmp(&b.id))
    });
    items
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dedup_converges_deterministically_without_pingpong() {
        let mut a = TokenItem::new("GitHub".into(), "alice".into(), "JBSWY3DPEHPK3PXP".into(), 1000);
        a.id = "id-a".into();
        let mut b = TokenItem::new("GitHub".into(), "alice".into(), "jbsw-y3dp ehpk 3pxp==".into(), 2000);
        b.id = "id-b".into();

        let (res1, d1) = merge_and_dedup(&[a.clone()], &[b.clone()]);
        let (res2, d2) = merge_and_dedup(&[b.clone()], &[a.clone()]);
        assert_eq!(d1.len(), 1);
        assert_eq!(d2.len(), 1);
        assert_eq!(res1, res2, "both devices must converge byte-identically");
        let active: Vec<_> = res1.iter().filter(|x| !x.deleted).collect();
        assert_eq!(active.len(), 1);
        assert_eq!(active[0].id, "id-b");
        let loser = res1.iter().find(|x| x.id == "id-a").unwrap();
        assert!(loser.deleted);
        assert_eq!(loser.updated_at_ms, 2001);
    }
}
