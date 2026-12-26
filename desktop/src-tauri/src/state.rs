use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use tokikey_core::crypto::{
    make_encrypted_vault, make_plaintext_vault, open_vault, ENC_ARGON2_AESGCM, ENC_NONE,
};
use tokikey_core::model::{TokenItem, VaultFile};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SyncSettings {
    #[serde(default)]
    pub enabled: bool,
    #[serde(default)]
    pub server_url: String,
    #[serde(default)]
    pub space_id: String,
    /// "token" | "account" (user chooses Bearer token or username+password)
    #[serde(default = "default_auth_mode")]
    pub auth_mode: String,
    #[serde(default)]
    pub sync_token: String,
    #[serde(default)]
    pub auth_username: String,
    #[serde(default)]
    pub auth_password: String,
    /// "e2ee" (recommended) | "plain" (explicit user choice for trusted self-hosted LAN)
    #[serde(default = "default_sync_mode")]
    pub mode: String,
    #[serde(default)]
    pub sync_passphrase: String,
    /// When true, silently auto-pulls updates on startup without prompting
    #[serde(default)]
    pub auto_sync_silent: bool,
    #[serde(default)]
    pub last_server_rev: i64,
    #[serde(default)]
    pub last_sync_ms: i64,
    #[serde(default)]
    pub sync_salt_b64: String,
    #[serde(default = "default_device_name")]
    pub device_name: String,
    /// Last synced fingerprint per token ID: enables zero-traffic no-op checks & delta-only uploads.
    #[serde(default)]
    pub synced_fingerprints: HashMap<String, String>,
}

fn default_device_name() -> String {
    let host = std::env::var("COMPUTERNAME")
        .or_else(|_| std::env::var("HOSTNAME"))
        .unwrap_or_else(|_| "Desktop".to_string());
    format!("PC-{}", host.trim())
}

fn default_auth_mode() -> String {
    "token".to_string()
}

fn default_sync_mode() -> String {
    "e2ee".to_string()
}

impl Default for SyncSettings {
    fn default() -> Self {
        Self {
            enabled: false,
            server_url: String::new(),
            space_id: "personal".to_string(),
            auth_mode: default_auth_mode(),
            sync_token: String::new(),
            auth_username: String::new(),
            auth_password: String::new(),
            mode: default_sync_mode(),
            sync_passphrase: String::new(),
            auto_sync_silent: false,
            last_server_rev: 0,
            last_sync_ms: 0,
            sync_salt_b64: String::new(),
            device_name: default_device_name(),
            synced_fingerprints: HashMap::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChangeLogEntry {
    pub id: String,
    pub time_ms: i64,
    pub device: String,
    pub action: String, // add | edit | delete | restore | dedup | sync_push | sync_pull | sync_noop
    pub detail: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppearanceSettings {
    #[serde(default = "default_backdrop")]
    pub backdrop: String, // "mica" | "mica_alt" | "acrylic" | "solid"
    #[serde(default = "default_color_mode")]
    pub color_mode: String, // "system" | "dark" | "light"
    #[serde(default = "default_accent")]
    pub accent: String,
    #[serde(default = "default_glass")]
    pub glass_intensity: f32,
    #[serde(default = "default_opacity")]
    pub surface_opacity: f32,
    #[serde(default = "default_wp_clarity")]
    pub wallpaper_clarity: f32,
    #[serde(default = "default_wp_opacity")]
    pub wallpaper_opacity: f32,
    #[serde(default)]
    pub has_wallpaper: bool,
    #[serde(default = "default_columns")]
    pub columns: u8, // 1 | 2 | 3
    #[serde(default = "default_display_mode")]
    pub display_mode: String, // "avatar_code" | "avatar_name_code"
    #[serde(default = "default_true_ap")]
    pub keep_glass_unfocused: bool,
}

fn default_backdrop() -> String { "mica_alt".to_string() }
fn default_color_mode() -> String { "system".to_string() }
fn default_accent() -> String { "#4A9EFF".to_string() }
fn default_glass() -> f32 { 0.65 }
fn default_opacity() -> f32 { 0.78 }
fn default_wp_clarity() -> f32 { 0.85 }
fn default_wp_opacity() -> f32 { 0.35 }
fn default_columns() -> u8 { 2 }
fn default_display_mode() -> String { "avatar_name_code".to_string() }
fn default_true_ap() -> bool { true }

impl Default for AppearanceSettings {
    fn default() -> Self {
        Self {
            backdrop: default_backdrop(),
            color_mode: default_color_mode(),
            accent: default_accent(),
            glass_intensity: default_glass(),
            surface_opacity: default_opacity(),
            wallpaper_clarity: default_wp_clarity(),
            wallpaper_opacity: default_wp_opacity(),
            has_wallpaper: false,
            columns: default_columns(),
            display_mode: default_display_mode(),
            keep_glass_unfocused: true,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AppSettings {
    #[serde(default = "default_theme")]
    pub theme: String,
    #[serde(default = "default_clear_sec")]
    pub clipboard_clear_sec: u32,
    #[serde(default = "default_true")]
    pub show_next_code: bool,
    #[serde(default = "default_quick_hotkey")]
    pub quick_hotkey: String,
    #[serde(default = "default_true")]
    pub close_to_tray: bool,
    #[serde(default = "default_update_channel")]
    pub update_channel: String,
    #[serde(default)]
    pub appearance: AppearanceSettings,
    #[serde(default)]
    pub sync: SyncSettings,
}

fn default_theme() -> String {
    "twilight".to_string()
}
fn default_clear_sec() -> u32 {
    30
}
fn default_true() -> bool {
    true
}
fn default_quick_hotkey() -> String {
    "Alt+Shift+K".to_string()
}
fn default_update_channel() -> String {
    "direct".to_string()
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            theme: default_theme(),
            clipboard_clear_sec: default_clear_sec(),
            show_next_code: true,
            quick_hotkey: default_quick_hotkey(),
            close_to_tray: true,
            update_channel: default_update_channel(),
            appearance: AppearanceSettings::default(),
            sync: SyncSettings::default(),
        }
    }
}

pub struct AppStateInner {
    pub data_dir: PathBuf,
    pub settings: AppSettings,
    pub encrypted_on_disk: bool,
    pub unlocked: bool,
    pub passphrase: Option<String>,
    pub items: Vec<TokenItem>,
    pub change_logs: Vec<ChangeLogEntry>,
}

pub struct AppState(pub Mutex<AppStateInner>);

pub fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

pub fn now_sec() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn resolve_data_dir() -> PathBuf {
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            if dir.join("portable.flag").exists() || dir.join("tokikey-data").exists() {
                return dir.join("tokikey-data");
            }
        }
    }
    dirs::config_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("TokiKey")
}

impl AppStateInner {
    pub fn load() -> Self {
        let data_dir = resolve_data_dir();
        let _ = fs::create_dir_all(&data_dir);

        let settings_path = data_dir.join("settings.json");
        let settings = fs::read_to_string(&settings_path)
            .ok()
            .and_then(|s| serde_json::from_str::<AppSettings>(&s).ok())
            .unwrap_or_default();

        let vault_path = data_dir.join("vault.tokivault");
        let mut encrypted_on_disk = false;
        let mut unlocked = true;
        let mut items = Vec::new();

        if let Ok(raw) = fs::read_to_string(&vault_path) {
            if let Ok(vault) = serde_json::from_str::<VaultFile>(&raw) {
                if vault.encryption == ENC_ARGON2_AESGCM {
                    encrypted_on_disk = true;
                    unlocked = false;
                } else if vault.encryption == ENC_NONE {
                    items = open_vault(&vault, None).unwrap_or_default();
                }
            }
        }

        let change_logs = fs::read_to_string(data_dir.join("change-logs.json"))
            .ok()
            .and_then(|s| serde_json::from_str::<Vec<ChangeLogEntry>>(&s).ok())
            .unwrap_or_default();

        Self {
            data_dir,
            settings,
            encrypted_on_disk,
            unlocked,
            passphrase: None,
            items,
            change_logs,
        }
    }

    pub fn change_logs_path(&self) -> PathBuf {
        self.data_dir.join("change-logs.json")
    }

    pub fn record_change(&mut self, device: &str, action: &str, detail: String) {
        let entry = ChangeLogEntry {
            id: uuid::Uuid::new_v4().to_string(),
            time_ms: now_ms(),
            device: if device.trim().is_empty() {
                self.settings.sync.device_name.clone()
            } else {
                device.to_string()
            },
            action: action.to_string(),
            detail,
        };
        self.change_logs.push(entry);
        if self.change_logs.len() > 100 {
            let drop_n = self.change_logs.len() - 100;
            self.change_logs.drain(0..drop_n);
        }
        if let Ok(raw) = serde_json::to_string(&self.change_logs) {
            let _ = atomic_write(&self.change_logs_path(), raw.as_bytes());
        }
    }

    pub fn vault_path(&self) -> PathBuf {
        self.data_dir.join("vault.tokivault")
    }

    pub fn settings_path(&self) -> PathBuf {
        self.data_dir.join("settings.json")
    }

    pub fn wallpaper_path(&self) -> PathBuf {
        self.data_dir.join("wallpaper.dataurl")
    }

    pub fn save_settings(&self) -> Result<(), String> {
        let raw = serde_json::to_string_pretty(&self.settings).map_err(|e| e.to_string())?;
        atomic_write(&self.settings_path(), raw.as_bytes())
    }

    pub fn save_vault(&self) -> Result<(), String> {
        let ts = now_ms();
        let vault = if self.encrypted_on_disk {
            let pass = self
                .passphrase
                .as_deref()
                .ok_or_else(|| "vault is locked".to_string())?;
            make_encrypted_vault(self.items.clone(), pass, ts).map_err(|e| e.to_string())?
        } else {
            make_plaintext_vault(self.items.clone(), ts)
        };
        let raw = serde_json::to_string_pretty(&vault).map_err(|e| e.to_string())?;
        atomic_write(&self.vault_path(), raw.as_bytes())
    }
}

fn atomic_write(path: &PathBuf, bytes: &[u8]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let tmp = path.with_extension("tmp");
    fs::write(&tmp, bytes).map_err(|e| e.to_string())?;
    fs::rename(&tmp, path).map_err(|e| e.to_string())
}
