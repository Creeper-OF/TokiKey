use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};

use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use serde::{Deserialize, Serialize};
use tokikey_core::crypto::{
    default_kdf_params, derive_key, open_sync_item, seal_sync_item_e2ee, seal_sync_item_plain,
};
use tokikey_core::merge::{
    dedup_items, item_state_fingerprint, merge_and_dedup, token_display_label,
};
use tokikey_core::model::{KdfParams, SyncEnvelope, TokenItem};

use crate::state::{now_ms, SyncSettings};

static SYNC_IN_FLIGHT: AtomicBool = AtomicBool::new(false);

struct SyncFlightGuard;
impl Drop for SyncFlightGuard {
    fn drop(&mut self) {
        SYNC_IN_FLIGHT.store(false, Ordering::SeqCst);
    }
}

#[derive(Debug, Serialize)]
pub struct SyncReport {
    pub accepted: usize,
    pub pulled: usize,
    pub deduped: usize,
    pub skipped_noop: bool,
    pub latest_rev: i64,
    pub clock_skew_ms: i64,
    pub synced_at_ms: i64,
    pub summary: String,
}

#[derive(Debug, Serialize)]
pub struct RemoteUpdateStatus {
    pub configured: bool,
    pub has_update: bool,
    pub remote_rev: i64,
    pub local_rev: i64,
    pub clock_skew_ms: i64,
}

#[derive(Deserialize)]
struct TimeResp {
    unix_ms: i64,
}

#[derive(Deserialize)]
struct StatusResp {
    latest_rev: i64,
    server_ms: i64,
}

#[derive(Serialize)]
struct SyncReq {
    since_rev: i64,
    device_name: String,
    change_summary: String,
    items: Vec<SyncEnvelope>,
}

#[derive(Deserialize)]
struct SyncResp {
    #[serde(default)]
    accepted: usize,
    latest_rev: i64,
    server_ms: i64,
    #[serde(default)]
    items: Vec<SyncEnvelope>,
}

fn build_auth_header(cfg: &SyncSettings) -> Result<String, String> {
    if cfg.auth_mode == "account" {
        if cfg.auth_username.trim().is_empty() || cfg.auth_password.is_empty() {
            return Err("账号密码模式下请填写同步账号和密码".to_string());
        }
        let raw = format!("{}:{}", cfg.auth_username.trim(), cfg.auth_password);
        Ok(format!("Basic {}", STANDARD.encode(raw.as_bytes())))
    } else {
        if cfg.sync_token.trim().is_empty() {
            return Err("未配置同步访问密钥 (Sync Token)".to_string());
        }
        Ok(format!("Bearer {}", cfg.sync_token.trim()))
    }
}

pub fn check_server_health_and_time(server_url: &str) -> Result<i64, String> {
    let base = server_url.trim().trim_end_matches('/');
    if base.is_empty() {
        return Err("请先填写自建服务端地址".to_string());
    }
    let url = format!("{base}/api/v1/time");
    let resp = ureq::get(&url)
        .timeout(std::time::Duration::from_secs(8))
        .call()
        .map_err(|e| format!("连接服务端失败: {e}"))?;
    let tr: TimeResp = resp
        .into_json()
        .map_err(|e| format!("服务端响应格式错误: {e}"))?;
    Ok(tr.unix_ms - now_ms())
}

pub fn check_remote_update(cfg: &SyncSettings) -> Result<RemoteUpdateStatus, String> {
    let base = cfg.server_url.trim().trim_end_matches('/');
    if base.is_empty() || cfg.space_id.trim().is_empty() {
        return Ok(RemoteUpdateStatus {
            configured: false,
            has_update: false,
            remote_rev: 0,
            local_rev: cfg.last_server_rev,
            clock_skew_ms: 0,
        });
    }
    let auth = build_auth_header(cfg)?;
    let url = format!("{base}/api/v1/spaces/{}/status", cfg.space_id.trim());
    let resp = ureq::get(&url)
        .timeout(std::time::Duration::from_secs(6))
        .set("Authorization", &auth)
        .call()
        .map_err(|e| format!("检查云端更新失败: {e}"))?;
    let st: StatusResp = resp
        .into_json()
        .map_err(|e| format!("解析云端状态失败: {e}"))?;
    Ok(RemoteUpdateStatus {
        configured: true,
        has_update: st.latest_rev > cfg.last_server_rev,
        remote_rev: st.latest_rev,
        local_rev: cfg.last_server_rev,
        clock_skew_ms: st.server_ms - now_ms(),
    })
}

fn summarize_dirty(dirty: &[&TokenItem], synced_fps: &HashMap<String, String>, use_e2ee: bool) -> String {
    let (mut added, mut edited, mut deleted) = (Vec::new(), Vec::new(), Vec::new());
    for it in dirty {
        let lbl = token_display_label(it);
        if it.deleted {
            deleted.push(lbl);
        } else if synced_fps.contains_key(&it.id) {
            edited.push(lbl);
        } else {
            added.push(lbl);
        }
    }
    let fmt = |verb: &str, list: &[String]| -> Option<String> {
        if list.is_empty() {
            return None;
        }
        if use_e2ee {
            return Some(format!("{verb} {} 条(加密)", list.len()));
        }
        let preview = list.iter().take(3).cloned().collect::<Vec<_>>().join("、");
        if list.len() > 3 {
            Some(format!("{verb} {} 条({preview} 等)", list.len()))
        } else {
            Some(format!("{verb} {preview}"))
        }
    };
    let parts: Vec<String> = [
        fmt("新增", &added),
        fmt("修改", &edited),
        fmt("删除", &deleted),
    ]
    .into_iter()
    .flatten()
    .collect();
    if parts.is_empty() {
        "增量同步".to_string()
    } else {
        parts.join("，")
    }
}

fn compute_fingerprints(items: &[TokenItem]) -> HashMap<String, String> {
    items
        .iter()
        .map(|it| (it.id.clone(), item_state_fingerprint(it)))
        .collect()
}

fn seal_items(
    items: &[&TokenItem],
    kdf_and_key: &Option<(KdfParams, [u8; 32])>,
) -> Result<Vec<SyncEnvelope>, String> {
    let mut out = Vec::with_capacity(items.len());
    for item in items {
        let env = if let Some((ref kdf, ref key)) = kdf_and_key {
            seal_sync_item_e2ee(item, kdf, key).map_err(|e| e.to_string())?
        } else {
            seal_sync_item_plain(item).map_err(|e| e.to_string())?
        };
        out.push(env);
    }
    Ok(out)
}

pub fn run_sync(
    cfg: &mut SyncSettings,
    local_items: &[TokenItem],
    sync_passphrase: Option<&str>,
) -> Result<(Vec<TokenItem>, SyncReport), String> {
    if SYNC_IN_FLIGHT.swap(true, Ordering::SeqCst) {
        return Err("已有同步任务正在进行中，请稍候".to_string());
    }
    let _guard = SyncFlightGuard;

    let base = cfg.server_url.trim().trim_end_matches('/');
    if base.is_empty() {
        return Err("未配置同步服务端地址".to_string());
    }
    if cfg.space_id.trim().is_empty() {
        return Err("未配置同步空间 ID".to_string());
    }
    let auth = build_auth_header(cfg)?;

    let (cleaned_local, pre_dedup_labels) = dedup_items(local_items);
    let dirty: Vec<&TokenItem> = cleaned_local
        .iter()
        .filter(|it| {
            cfg.synced_fingerprints
                .get(&it.id)
                .map(|fp| fp != &item_state_fingerprint(it))
                .unwrap_or(true)
        })
        .collect();

    // Fast path: zero local changes -> lightweight /status check first!
    if dirty.is_empty() {
        let st = check_remote_update(cfg)?;
        if !st.has_update {
            let synced_at_ms = now_ms();
            cfg.last_sync_ms = synced_at_ms;
            return Ok((
                cleaned_local,
                SyncReport {
                    accepted: 0,
                    pulled: 0,
                    deduped: pre_dedup_labels.len(),
                    skipped_noop: true,
                    latest_rev: st.remote_rev,
                    clock_skew_ms: st.clock_skew_ms,
                    synced_at_ms,
                    summary: "本地与云端内容一致，跳过上下行".to_string(),
                },
            ));
        }
    }

    let effective_pass = sync_passphrase
        .filter(|s| !s.is_empty())
        .or_else(|| (!cfg.sync_passphrase.is_empty()).then_some(cfg.sync_passphrase.as_str()));
    let use_e2ee = cfg.mode != "plain";
    let mut kdf_and_key: Option<(KdfParams, [u8; 32])> = None;
    if use_e2ee {
        let pass = effective_pass.ok_or_else(|| "端到端加密同步需要输入同步加密口令".to_string())?;
        let mut kdf = default_kdf_params();
        if !cfg.sync_salt_b64.is_empty() {
            kdf.salt_b64 = cfg.sync_salt_b64.clone();
        } else {
            cfg.sync_salt_b64 = kdf.salt_b64.clone();
        }
        let key = derive_key(pass, &kdf).map_err(|e| e.to_string())?;
        kdf_and_key = Some((kdf, key));
    }

    let mut total_accepted = 0usize;
    let mut latest_rev = cfg.last_server_rev;
    let mut server_ms = now_ms();
    let mut remote_envs: Vec<SyncEnvelope> = Vec::new();
    let mut push_summary = String::new();

    if dirty.is_empty() {
        // Pure download via GET /items?since= (zero upload, zero snapshot created on server)
        let url = format!(
            "{base}/api/v1/spaces/{}/items?since={}",
            cfg.space_id.trim(),
            cfg.last_server_rev
        );
        let resp = ureq::get(&url)
            .timeout(std::time::Duration::from_secs(12))
            .set("Authorization", &auth)
            .call()
            .map_err(|e| format!("拉取云端变更失败: {e}"))?;
        let pull_resp: SyncResp = resp
            .into_json()
            .map_err(|e| format!("解析拉取结果失败: {e}"))?;
        latest_rev = pull_resp.latest_rev;
        server_ms = pull_resp.server_ms;
        remote_envs = pull_resp.items;
    } else {
        // Delta-only upload of dirty items with device name + change summary
        push_summary = summarize_dirty(&dirty, &cfg.synced_fingerprints, use_e2ee);
        let push_envelopes = seal_items(&dirty, &kdf_and_key)?;
        let url = format!("{base}/api/v1/spaces/{}/sync", cfg.space_id.trim());
        let req_body = SyncReq {
            since_rev: cfg.last_server_rev,
            device_name: cfg.device_name.clone(),
            change_summary: push_summary.clone(),
            items: push_envelopes,
        };
        let resp = ureq::post(&url)
            .timeout(std::time::Duration::from_secs(12))
            .set("Authorization", &auth)
            .send_json(serde_json::to_value(req_body).map_err(|e| e.to_string())?)
            .map_err(|e| format!("同步请求失败: {e}"))?;
        let sync_resp: SyncResp = resp
            .into_json()
            .map_err(|e| format!("解析同步结果失败: {e}"))?;
        total_accepted = sync_resp.accepted;
        latest_rev = sync_resp.latest_rev;
        server_ms = sync_resp.server_ms;
        remote_envs = sync_resp.items;
    }

    let mut remote_items = Vec::with_capacity(remote_envs.len());
    for env in &remote_envs {
        let item = open_sync_item(env, effective_pass)
            .map_err(|e| format!("解密远端条目 {} 失败: {e}", env.id))?;
        remote_items.push(item);
    }

    let (merged, post_dedup_labels) = merge_and_dedup(&cleaned_local, &remote_items);
    let total_deduped = pre_dedup_labels.len() + post_dedup_labels.len();

    // If cross-device dedup produced new deterministic tombstones, push ONLY those tombstones once.
    if !post_dedup_labels.is_empty() {
        let before_fps = compute_fingerprints(&cleaned_local);
        let dedup_tombstones: Vec<&TokenItem> = merged
            .iter()
            .filter(|it| {
                it.deleted
                    && before_fps
                        .get(&it.id)
                        .map(|fp| fp != &item_state_fingerprint(it))
                        .unwrap_or(true)
            })
            .collect();
        if !dedup_tombstones.is_empty() {
            let envs = seal_items(&dedup_tombstones, &kdf_and_key)?;
            let url = format!("{base}/api/v1/spaces/{}/sync", cfg.space_id.trim());
            let dsum = format!("自动去重合并 {} 条重复令牌", dedup_tombstones.len());
            if let Ok(resp) = ureq::post(&url)
                .timeout(std::time::Duration::from_secs(10))
                .set("Authorization", &auth)
                .send_json(serde_json::to_value(SyncReq {
                    since_rev: latest_rev,
                    device_name: cfg.device_name.clone(),
                    change_summary: dsum,
                    items: envs,
                }).map_err(|e| e.to_string())?)
            {
                if let Ok(sr) = resp.into_json::<SyncResp>() {
                    total_accepted += sr.accepted;
                    latest_rev = sr.latest_rev;
                    server_ms = sr.server_ms;
                }
            }
        }
    }

    // Build human-readable local diff summary
    let mut summary_parts = Vec::new();
    if !push_summary.is_empty() && total_accepted > 0 {
        summary_parts.push(format!("上行：{push_summary}"));
    }
    if !remote_items.is_empty() {
        let mut r_add = Vec::new();
        let mut r_del = Vec::new();
        let mut r_edit = Vec::new();
        let local_by_id: HashMap<&str, &TokenItem> =
            cleaned_local.iter().map(|x| (x.id.as_str(), x)).collect();
        for ri in &remote_items {
            let lbl = token_display_label(ri);
            match local_by_id.get(ri.id.as_str()) {
                None => {
                    if !ri.deleted {
                        r_add.push(lbl);
                    }
                }
                Some(li) if *li != ri => {
                    if ri.deleted && !li.deleted {
                        r_del.push(lbl);
                    } else if !ri.deleted {
                        r_edit.push(lbl);
                    }
                }
                _ => {}
            }
        }
        if !r_add.is_empty() {
            summary_parts.push(format!("下行新增 {}", r_add.join("、")));
        }
        if !r_edit.is_empty() {
            summary_parts.push(format!("下行更新 {}", r_edit.join("、")));
        }
        if !r_del.is_empty() {
            summary_parts.push(format!("下行删除 {}", r_del.join("、")));
        }
    }
    if total_deduped > 0 {
        summary_parts.push(format!("自动去重 {total_deduped} 条"));
    }
    let summary = if summary_parts.is_empty() {
        "同步完成，无新增差异".to_string()
    } else {
        summary_parts.join("；")
    };

    let synced_at_ms = now_ms();
    let clock_skew_ms = server_ms - synced_at_ms;
    cfg.last_server_rev = latest_rev;
    cfg.last_sync_ms = synced_at_ms;
    cfg.synced_fingerprints = compute_fingerprints(&merged);

    Ok((
        merged,
        SyncReport {
            accepted: total_accepted,
            pulled: remote_items.len(),
            deduped: total_deduped,
            skipped_noop: false,
            latest_rev,
            clock_skew_ms,
            synced_at_ms,
            summary,
        },
    ))
}
