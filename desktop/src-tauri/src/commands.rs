use std::fs;

use serde::{Deserialize, Serialize};
use tauri::{AppHandle, Emitter, Manager, State, WebviewWindow};
use tokikey_core::crypto::{make_encrypted_vault, make_plaintext_vault, open_vault};
use tokikey_core::merge::{content_fingerprint, merge_and_dedup, token_display_label};
use tokikey_core::migration::{export_google_migration_uris, parse_google_migration_uri};
use tokikey_core::model::{CodeSnapshot, HashAlgorithm, TokenItem, TokenType, VaultFile};
use tokikey_core::otp::{compute_snapshot, decode_base32, normalize_base32};
use tokikey_core::uri::{format_otpauth_uri, parse_otpauth_uri};
use uuid::Uuid;

use crate::autostart::{is_autostart_enabled, set_autostart_enabled};
use crate::backdrop::apply_window_backdrop;
use crate::qr::{decode_qr_from_image_b64, render_qr_svg};
use crate::state::{now_ms, now_sec, AppSettings, AppState, AppearanceSettings, ChangeLogEntry};
use crate::sync::{check_remote_update as do_check_remote, check_server_health_and_time, run_sync, RemoteUpdateStatus, SyncReport};
use crate::update::{check_github_update, current_app_version, open_github_url, UpdateCheckResult};

#[derive(Serialize)]
pub struct BootstrapInfo {
    pub app_version: String,
    pub autostart_enabled: bool,
    pub data_dir: String,
    pub encrypted_on_disk: bool,
    pub unlocked: bool,
    pub settings: AppSettings,
}

#[derive(Serialize)]
pub struct TokenView {
    pub item: TokenItem,
    pub snapshot: CodeSnapshot,
}

#[derive(Deserialize)]
pub struct TokenInput {
    pub id: Option<String>,
    pub issuer: String,
    pub account: String,
    pub secret: String,
    pub token_type: TokenType,
    pub algorithm: HashAlgorithm,
    pub digits: u32,
    pub period: u64,
    pub counter: u64,
    pub group: String,
    pub icon: String,
    pub color: String,
    pub pinned: bool,
    pub note: String,
}

#[derive(Serialize)]
pub struct ImportSummary {
    pub added: usize,
    pub skipped: usize,
    pub errors: Vec<String>,
    pub pair_uri: Option<String>,
}

#[derive(Serialize)]
pub struct MigrationBatchOut {
    pub uri: String,
    pub qr_svg: String,
}

#[tauri::command]
pub fn get_bootstrap(state: State<'_, AppState>) -> Result<BootstrapInfo, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    Ok(BootstrapInfo {
        app_version: current_app_version().to_string(),
        autostart_enabled: is_autostart_enabled(),
        data_dir: guard.data_dir.display().to_string(),
        encrypted_on_disk: guard.encrypted_on_disk,
        unlocked: guard.unlocked,
        settings: guard.settings.clone(),
    })
}

#[tauri::command]
pub fn unlock_vault(state: State<'_, AppState>, passphrase: String) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.encrypted_on_disk {
        guard.unlocked = true;
        return Ok(true);
    }
    let raw = fs::read_to_string(guard.vault_path()).map_err(|e| format!("读取保险库失败: {e}"))?;
    let vault: VaultFile = serde_json::from_str(&raw).map_err(|e| format!("保险库格式错误: {e}"))?;
    let items = open_vault(&vault, Some(&passphrase)).map_err(|e| format!("解锁失败: {e}"))?;
    guard.items = items;
    guard.passphrase = Some(passphrase);
    guard.unlocked = true;
    Ok(true)
}

#[tauri::command]
pub fn lock_vault(state: State<'_, AppState>) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.encrypted_on_disk {
        return Err("当前为免密模式，如需锁定请先在「安全设置」中启用主密码加密".to_string());
    }
    guard.items.clear();
    guard.passphrase = None;
    guard.unlocked = false;
    Ok(true)
}

#[tauri::command]
pub fn list_tokens_with_codes(state: State<'_, AppState>) -> Result<Vec<TokenView>, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let ts = now_sec();
    let mut active: Vec<&TokenItem> = guard.items.iter().filter(|i| !i.deleted).collect();
    active.sort_by(|a, b| {
        b.pinned
            .cmp(&a.pinned)
            .then_with(|| a.issuer.to_lowercase().cmp(&b.issuer.to_lowercase()))
            .then_with(|| a.account.to_lowercase().cmp(&b.account.to_lowercase()))
    });
    let mut out = Vec::with_capacity(active.len());
    for item in active {
        let snap = compute_snapshot(item, ts).unwrap_or(CodeSnapshot {
            id: item.id.clone(),
            code: "------".to_string(),
            next_code: None,
            remaining_sec: 0,
            period: item.period,
        });
        out.push(TokenView {
            item: item.clone(),
            snapshot: snap,
        });
    }
    Ok(out)
}

#[tauri::command]
pub fn save_token(state: State<'_, AppState>, input: TokenInput) -> Result<TokenItem, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let secret = normalize_base32(&input.secret);
    decode_base32(&secret).map_err(|e| format!("密钥 Base32 格式无效: {e}"))?;

    let ts = now_ms();
    let digits = if input.token_type == TokenType::Steam {
        5
    } else {
        input.digits.clamp(4, 10)
    };
    let period = if input.token_type == TokenType::Steam {
        30
    } else if input.period == 0 {
        30
    } else {
        input.period
    };
    let algorithm = if input.token_type == TokenType::Steam {
        HashAlgorithm::Sha1
    } else {
        input.algorithm
    };

    if let Some(id) = input.id.filter(|s| !s.is_empty()) {
        if let Some(existing) = guard.items.iter_mut().find(|i| i.id == id) {
            existing.issuer = input.issuer.trim().to_string();
            existing.account = input.account.trim().to_string();
            existing.secret = secret;
            existing.token_type = input.token_type;
            existing.algorithm = algorithm;
            existing.digits = digits;
            existing.period = period;
            existing.counter = input.counter;
            existing.group = input.group.trim().to_string();
            existing.icon = input.icon.trim().to_string();
            existing.color = input.color.trim().to_string();
            existing.pinned = input.pinned;
            existing.note = input.note.trim().to_string();
            existing.updated_at_ms = ts;
            existing.deleted = false;
            let cloned = existing.clone();
            let lbl = token_display_label(&cloned);
            guard.record_change("", "edit", format!("修改了令牌 {lbl}"));
            guard.save_vault()?;
            return Ok(cloned);
        }
    }

    let item = TokenItem {
        id: Uuid::new_v4().to_string(),
        issuer: input.issuer.trim().to_string(),
        account: input.account.trim().to_string(),
        secret,
        token_type: input.token_type,
        algorithm,
        digits,
        period,
        counter: input.counter,
        group: input.group.trim().to_string(),
        icon: input.icon.trim().to_string(),
        color: input.color.trim().to_string(),
        pinned: input.pinned,
        note: input.note.trim().to_string(),
        created_at_ms: ts,
        updated_at_ms: ts,
        deleted: false,
    };
    let fp = content_fingerprint(&item);
    if let Some(dup) = guard
        .items
        .iter()
        .find(|e| !e.deleted && content_fingerprint(e) == fp)
    {
        return Err(format!(
            "已存在相同密钥的令牌：{}（已自动去重阻止重复添加）",
            token_display_label(dup)
        ));
    }
    let lbl = token_display_label(&item);
    guard.items.push(item.clone());
    guard.record_change("", "add", format!("新增了令牌 {lbl}"));
    guard.save_vault()?;
    Ok(item)
}

#[tauri::command]
pub fn delete_token(state: State<'_, AppState>, id: String) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let ts = now_ms();
    if let Some(item) = guard.items.iter_mut().find(|i| i.id == id) {
        let lbl = token_display_label(item);
        item.deleted = true;
        item.updated_at_ms = ts;
        guard.record_change("", "delete", format!("删除了令牌 {lbl}"));
        guard.save_vault()?;
        return Ok(true);
    }
    Ok(false)
}

#[tauri::command]
pub fn toggle_pin(state: State<'_, AppState>, id: String) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let ts = now_ms();
    if let Some(item) = guard.items.iter_mut().find(|i| i.id == id && !i.deleted) {
        item.pinned = !item.pinned;
        item.updated_at_ms = ts;
        let pinned = item.pinned;
        guard.save_vault()?;
        return Ok(pinned);
    }
    Err("未找到对应令牌".to_string())
}

#[tauri::command]
pub fn increment_hotp(state: State<'_, AppState>, id: String) -> Result<u64, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let ts = now_ms();
    if let Some(item) = guard.items.iter_mut().find(|i| i.id == id && !i.deleted) {
        item.counter = item.counter.saturating_add(1);
        item.updated_at_ms = ts;
        let next = item.counter;
        guard.save_vault()?;
        return Ok(next);
    }
    Err("未找到对应令牌".to_string())
}

fn ingest_uri_lines(existing: &mut Vec<TokenItem>, text: &str) -> ImportSummary {
    let ts = now_ms();
    let mut added = 0usize;
    let mut skipped = 0usize;
    let mut errors = Vec::new();
    let mut pair_uri: Option<String> = None;

    for raw_line in text.lines() {
        let line = raw_line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        if line.starts_with("tokikey-sync://") {
            pair_uri = Some(line.to_string());
            continue;
        }
        let parsed_res: Result<Vec<TokenItem>, String> = if line.starts_with("otpauth-migration://") {
            parse_google_migration_uri(line, ts).map_err(|e| e.to_string())
        } else if line.starts_with("otpauth://") {
            parse_otpauth_uri(line, ts).map(|i| vec![i]).map_err(|e| e.to_string())
        } else {
            Err(format!("未识别的 URI 格式: {}", &line.chars().take(36).collect::<String>()))
        };

        match parsed_res {
            Ok(batch) => {
                for item in batch {
                    let fp = content_fingerprint(&item);
                    let dup = existing
                        .iter()
                        .any(|e| !e.deleted && content_fingerprint(e) == fp);
                    if dup {
                        skipped += 1;
                    } else {
                        existing.push(item);
                        added += 1;
                    }
                }
            }
            Err(e) => errors.push(e),
        }
    }
    ImportSummary { added, skipped, errors, pair_uri }
}

#[tauri::command]
pub fn import_uris_text(state: State<'_, AppState>, text: String) -> Result<ImportSummary, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let summary = ingest_uri_lines(&mut guard.items, &text);
    if summary.added > 0 {
        guard.record_change(
            "",
            "add",
            format!("导入 {} 条令牌（去重跳过 {} 条）", summary.added, summary.skipped),
        );
        guard.save_vault()?;
    }
    Ok(summary)
}

#[tauri::command]
pub fn import_qr_image(state: State<'_, AppState>, image_b64: String) -> Result<ImportSummary, String> {
    let decoded = decode_qr_from_image_b64(&image_b64)?;
    let combined = decoded.join("\n");
    import_uris_text(state, combined)
}

#[tauri::command]
pub fn import_vault_json(
    state: State<'_, AppState>,
    json_text: String,
    passphrase: Option<String>,
) -> Result<ImportSummary, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let vault: VaultFile =
        serde_json::from_str(&json_text).map_err(|e| format!("无效的备份文件 JSON: {e}"))?;
    let incoming = open_vault(&vault, passphrase.as_deref()).map_err(|e| format!("打开备份失败: {e}"))?;
    let before = guard.items.iter().filter(|i| !i.deleted).count();
    let (merged, deduped) = merge_and_dedup(&guard.items, &incoming);
    guard.items = merged;
    let after = guard.items.iter().filter(|i| !i.deleted).count();
    let added = after.saturating_sub(before);
    if added > 0 || !deduped.is_empty() {
        guard.record_change(
            "",
            "add",
            format!("从备份合并新增 {} 条，自动去重 {} 条", added, deduped.len()),
        );
    }
    guard.save_vault()?;
    Ok(ImportSummary {
        added,
        skipped: incoming.len().saturating_sub(added),
        errors: Vec::new(),
        pair_uri: None,
    })
}

#[tauri::command]
pub fn list_deleted_tokens(state: State<'_, AppState>) -> Result<Vec<TokenItem>, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let mut deleted: Vec<TokenItem> = guard.items.iter().filter(|i| i.deleted).cloned().collect();
    deleted.sort_by(|a, b| b.updated_at_ms.cmp(&a.updated_at_ms));
    Ok(deleted)
}

#[tauri::command]
pub fn restore_token(state: State<'_, AppState>, id: String) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let ts = now_ms();
    if let Some(item) = guard.items.iter_mut().find(|i| i.id == id && i.deleted) {
        item.deleted = false;
        item.updated_at_ms = ts;
        guard.save_vault()?;
        return Ok(true);
    }
    Ok(false)
}

#[tauri::command]
pub fn purge_token(state: State<'_, AppState>, id: String) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let before = guard.items.len();
    guard.items.retain(|i| !(i.id == id && i.deleted));
    if guard.items.len() != before {
        guard.save_vault()?;
        return Ok(true);
    }
    Ok(false)
}

#[tauri::command]
pub fn check_remote_update(state: State<'_, AppState>) -> Result<RemoteUpdateStatus, String> {
    let cfg = {
        let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
        guard.settings.sync.clone()
    };
    do_check_remote(&cfg)
}

#[tauri::command]
pub fn export_plain_uris(state: State<'_, AppState>) -> Result<String, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let lines: Vec<String> = guard
        .items
        .iter()
        .filter(|i| !i.deleted)
        .map(format_otpauth_uri)
        .collect();
    Ok(lines.join("\n"))
}

#[tauri::command]
pub fn export_vault_json(
    state: State<'_, AppState>,
    encrypt: bool,
    passphrase: Option<String>,
) -> Result<String, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let active: Vec<TokenItem> = guard.items.iter().filter(|i| !i.deleted).cloned().collect();
    let ts = now_ms();
    let vault = if encrypt {
        let pass = passphrase
            .filter(|s| !s.is_empty())
            .ok_or_else(|| "加密导出需要填写备份密码".to_string())?;
        make_encrypted_vault(active, &pass, ts).map_err(|e| e.to_string())?
    } else {
        make_plaintext_vault(active, ts)
    };
    serde_json::to_string_pretty(&vault).map_err(|e| e.to_string())
}

#[tauri::command]
pub fn export_google_migration(state: State<'_, AppState>) -> Result<Vec<MigrationBatchOut>, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let uris = export_google_migration_uris(&guard.items, 8);
    let mut batches = Vec::with_capacity(uris.len());
    for uri in uris {
        let qr_svg = render_qr_svg(&uri)?;
        batches.push(MigrationBatchOut { uri, qr_svg });
    }
    Ok(batches)
}

#[tauri::command]
pub fn get_token_qr_svg(state: State<'_, AppState>, id: String) -> Result<MigrationBatchOut, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let item = guard
        .items
        .iter()
        .find(|i| i.id == id && !i.deleted)
        .ok_or_else(|| "未找到对应令牌".to_string())?;
    let uri = format_otpauth_uri(item);
    let qr_svg = render_qr_svg(&uri)?;
    Ok(MigrationBatchOut { uri, qr_svg })
}

#[tauri::command]
pub fn set_vault_encryption(
    state: State<'_, AppState>,
    enable: bool,
    new_passphrase: Option<String>,
) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("请先解锁当前保险库再切换加密模式".to_string());
    }
    if enable {
        let pass = new_passphrase
            .filter(|s| s.len() >= 4)
            .ok_or_else(|| "主密码长度至少为 4 位".to_string())?;
        guard.encrypted_on_disk = true;
        guard.passphrase = Some(pass);
    } else {
        guard.encrypted_on_disk = false;
        guard.passphrase = None;
    }
    guard.save_vault()?;
    Ok(guard.encrypted_on_disk)
}

#[tauri::command]
pub fn update_settings(state: State<'_, AppState>, settings: AppSettings) -> Result<AppSettings, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    guard.settings = settings;
    guard.save_settings()?;
    Ok(guard.settings.clone())
}

#[tauri::command]
pub fn test_sync_server(server_url: String) -> Result<i64, String> {
    check_server_health_and_time(&server_url)
}

#[tauri::command]
pub fn sync_now(
    state: State<'_, AppState>,
    sync_passphrase: Option<String>,
) -> Result<SyncReport, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("请先解锁保险库再同步".to_string());
    }
    let mut sync_cfg = guard.settings.sync.clone();
    let effective_pass = sync_passphrase
        .filter(|s| !s.is_empty())
        .or_else(|| guard.passphrase.clone());
    let (merged, report) = run_sync(&mut sync_cfg, &guard.items, effective_pass.as_deref())?;
    guard.settings.sync = sync_cfg;
    if !report.skipped_noop {
        guard.items = merged;
        let act = if report.accepted > 0 { "sync_push" } else { "sync_pull" };
        guard.record_change("", act, report.summary.clone());
        guard.save_vault()?;
    }
    guard.save_settings()?;
    Ok(report)
}

#[tauri::command]
pub fn list_change_logs(state: State<'_, AppState>) -> Result<Vec<ChangeLogEntry>, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    let mut logs = guard.change_logs.clone();
    logs.reverse();
    Ok(logs)
}

#[tauri::command]
pub fn clear_change_logs(state: State<'_, AppState>) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    guard.change_logs.clear();
    let _ = fs::remove_file(guard.change_logs_path());
    Ok(true)
}

#[tauri::command]
pub fn export_single_token_json(state: State<'_, AppState>, id: String) -> Result<String, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.unlocked {
        return Err("保险库已锁定".to_string());
    }
    let item = guard
        .items
        .iter()
        .find(|i| i.id == id && !i.deleted)
        .cloned()
        .ok_or_else(|| "未找到对应令牌".to_string())?;
    let vault = make_plaintext_vault(vec![item], now_ms());
    serde_json::to_string_pretty(&vault).map_err(|e| e.to_string())
}

#[tauri::command]
pub fn apply_appearance(
    app: AppHandle,
    state: State<'_, AppState>,
    appearance: AppearanceSettings,
) -> Result<AppearanceSettings, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    guard.settings.appearance = appearance.clone();
    guard.save_settings()?;
    if let Some(w) = app.get_webview_window("main") {
        apply_window_backdrop(&w, &appearance);
    }
    if let Some(w) = app.get_webview_window("quick") {
        apply_window_backdrop(&w, &appearance);
    }
    let _ = app.emit("appearance-changed", ());
    Ok(appearance)
}

#[tauri::command]
pub fn set_wallpaper(app: AppHandle, state: State<'_, AppState>, data_url: String) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !data_url.starts_with("data:image/") {
        return Err("壁纸格式无效".to_string());
    }
    fs::write(guard.wallpaper_path(), data_url.as_bytes()).map_err(|e| e.to_string())?;
    guard.settings.appearance.has_wallpaper = true;
    guard.save_settings()?;
    let _ = app.emit("appearance-changed", ());
    Ok(true)
}

#[tauri::command]
pub fn clear_wallpaper(app: AppHandle, state: State<'_, AppState>) -> Result<bool, String> {
    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    let _ = fs::remove_file(guard.wallpaper_path());
    guard.settings.appearance.has_wallpaper = false;
    guard.save_settings()?;
    let _ = app.emit("appearance-changed", ());
    Ok(true)
}

#[tauri::command]
pub fn get_wallpaper(state: State<'_, AppState>) -> Result<Option<String>, String> {
    let guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    if !guard.settings.appearance.has_wallpaper {
        return Ok(None);
    }
    Ok(fs::read_to_string(guard.wallpaper_path()).ok())
}

#[tauri::command]
pub fn set_quick_hotkey(
    app: AppHandle,
    state: State<'_, AppState>,
    hotkey: String,
) -> Result<String, String> {
    let main_win = app
        .get_webview_window("main")
        .ok_or_else(|| "主窗口未就绪".to_string())?;
    let hwnd = main_win.hwnd().map_err(|e| e.to_string())?;
    let canonical = crate::hotkey::register(hwnd.0 as _, &hotkey)?;

    let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
    guard.settings.quick_hotkey = canonical.clone();
    guard.save_settings()?;

    if let Some(rt) = app.try_state::<crate::QuickRuntime>() {
        if let Ok(slot) = rt.tray_quick_item.lock() {
            if let Some(item) = slot.as_ref() {
                let _ = item.set_text(crate::format_quick_menu_label(&canonical));
            }
        }
    }
    Ok(canonical)
}

#[tauri::command]
pub fn hide_quick_window(app: AppHandle) -> Result<(), String> {
    if let Some(w) = app.get_webview_window("quick") {
        w.hide().map_err(|e| e.to_string())?;
    }
    Ok(())
}

#[tauri::command]
pub fn open_main_window(app: AppHandle) -> Result<(), String> {
    if let Some(q) = app.get_webview_window("quick") {
        let _ = q.hide();
    }
    crate::show_main_window(&app);
    Ok(())
}

#[tauri::command]
pub fn win_minimize(win: WebviewWindow) -> Result<(), String> {
    win.minimize().map_err(|e| e.to_string())
}

#[tauri::command]
pub fn win_toggle_maximize(win: WebviewWindow) -> Result<bool, String> {
    let is_max = win.is_maximized().map_err(|e| e.to_string())?;
    if is_max {
        win.unmaximize().map_err(|e| e.to_string())?;
        Ok(false)
    } else {
        win.maximize().map_err(|e| e.to_string())?;
        Ok(true)
    }
}

#[tauri::command]
pub fn win_close(win: WebviewWindow, state: State<'_, AppState>) -> Result<(), String> {
    if win.label() == "quick" {
        return win.hide().map_err(|e| e.to_string());
    }
    let close_to_tray = state
        .0
        .lock()
        .map(|g| g.settings.close_to_tray)
        .unwrap_or(true);
    if close_to_tray {
        win.hide().map_err(|e| e.to_string())
    } else {
        win.close().map_err(|e| e.to_string())
    }
}

#[tauri::command]
pub fn win_start_drag(win: WebviewWindow) -> Result<(), String> {
    win.start_dragging().map_err(|e| e.to_string())
}

#[tauri::command]
pub fn get_autostart() -> bool {
    is_autostart_enabled()
}

#[tauri::command]
pub fn set_autostart(app: AppHandle, enable: bool) -> Result<bool, String> {
    let saved = set_autostart_enabled(enable)?;
    crate::sync_tray_autostart(&app, saved);
    Ok(saved)
}

#[tauri::command]
pub async fn check_for_updates(
    state: State<'_, AppState>,
    channel: Option<String>,
) -> Result<UpdateCheckResult, String> {
    let eff_channel = {
        let mut guard = state.0.lock().map_err(|_| "state lock poisoned".to_string())?;
        if let Some(ch) = channel {
            let norm = crate::update::normalize_channel(&ch).to_string();
            if guard.settings.update_channel != norm {
                guard.settings.update_channel = norm.clone();
                let _ = guard.save_settings();
            }
            norm
        } else {
            crate::update::normalize_channel(&guard.settings.update_channel).to_string()
        }
    };
    tauri::async_runtime::spawn_blocking(move || check_github_update(&eff_channel))
        .await
        .map_err(|e| format!("更新检查任务异常: {e}"))?
}

#[tauri::command]
pub fn open_external_url(url: String) -> Result<(), String> {
    open_github_url(&url)
}

#[tauri::command]
pub async fn download_and_install_update(
    app: AppHandle,
    download_url: String,
    latest_version: String,
    release_notes: String,
) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || {
        crate::self_update::download_and_hotswap(app, download_url, latest_version, release_notes)
    })
    .await
    .map_err(|e| format!("自动更新任务异常: {e}"))?
}
