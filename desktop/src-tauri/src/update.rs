use std::time::Duration;

use serde::{Deserialize, Serialize};

pub const REPO_SLUG: &str = "Creeper-OF/TokiKey";
pub const RELEASES_PAGE_URL: &str = "https://github.com/Creeper-OF/TokiKey/releases";
const LATEST_API_URL: &str = "https://api.github.com/repos/Creeper-OF/TokiKey/releases/latest";

#[derive(Debug, Clone, Serialize)]
pub struct UpdateCheckResult {
    pub current_version: String,
    pub latest_version: String,
    pub has_update: bool,
    pub release_url: String,
    pub download_url: String,
    pub release_notes: String,
    pub published_at: String,
}

#[derive(Deserialize)]
struct GhAsset {
    name: String,
    browser_download_url: String,
}

#[derive(Deserialize)]
struct GhRelease {
    tag_name: String,
    #[serde(default)]
    html_url: String,
    #[serde(default)]
    body: String,
    #[serde(default)]
    published_at: String,
    #[serde(default)]
    assets: Vec<GhAsset>,
}

pub fn current_app_version() -> &'static str {
    env!("CARGO_PKG_VERSION")
}

pub fn normalize_version(v: &str) -> String {
    v.trim()
        .trim_start_matches(['v', 'V'])
        .split('-')
        .next()
        .unwrap_or("")
        .to_string()
}

pub fn is_newer_version(candidate: &str, current: &str) -> bool {
    let parse = |s: &str| -> Vec<u32> {
        normalize_version(s)
            .split('.')
            .filter_map(|p| {
                let digits: String = p.chars().take_while(|c| c.is_ascii_digit()).collect();
                digits.parse::<u32>().ok()
            })
            .collect()
    };
    let a = parse(candidate);
    let b = parse(current);
    if a.is_empty() || b.is_empty() {
        return false;
    }
    let len = a.len().max(b.len());
    for i in 0..len {
        let av = *a.get(i).unwrap_or(&0);
        let bv = *b.get(i).unwrap_or(&0);
        if av != bv {
            return av > bv;
        }
    }
    false
}

pub fn check_github_update() -> Result<UpdateCheckResult, String> {
    let cur = current_app_version();
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(8))
        .build();

    let resp = agent
        .get(LATEST_API_URL)
        .set("Accept", "application/vnd.github+json")
        .set("User-Agent", &format!("TokiKey-Desktop/{cur}"))
        .call()
        .map_err(|e| format!("连接 GitHub 检查更新失败: {e}"))?;

    let rel: GhRelease = resp
        .into_json()
        .map_err(|e| format!("解析 GitHub Release 响应失败: {e}"))?;

    let latest = normalize_version(&rel.tag_name);
    let release_url = if rel.html_url.trim().is_empty() {
        RELEASES_PAGE_URL.to_string()
    } else {
        rel.html_url.trim().to_string()
    };
    let download_url = rel
        .assets
        .iter()
        .find(|a| {
            let n = a.name.to_ascii_lowercase();
            n.contains("tokikey-desktop-windows") && n.ends_with(".zip")
        })
        .map(|a| a.browser_download_url.clone())
        .unwrap_or_else(|| release_url.clone());

    Ok(UpdateCheckResult {
        current_version: normalize_version(cur),
        latest_version: latest.clone(),
        has_update: is_newer_version(&latest, cur),
        release_url,
        download_url,
        release_notes: rel.body.trim().to_string(),
        published_at: rel.published_at.trim().to_string(),
    })
}

pub fn open_github_url(url: &str) -> Result<(), String> {
    let trimmed = url.trim();
    let allowed = trimmed.starts_with("https://github.com/")
        || trimmed.starts_with("https://objects.githubusercontent.com/")
        || trimmed.starts_with("https://release-assets.githubusercontent.com/");
    if !allowed {
        return Err("仅允许打开 GitHub 官方发布链接".to_string());
    }

    #[cfg(target_os = "windows")]
    {
        use std::ffi::OsStr;
        use std::iter::once;
        use std::os::windows::ffi::OsStrExt;
        use std::ptr::null;

        #[link(name = "shell32")]
        extern "system" {
            fn ShellExecuteW(
                hwnd: *mut std::ffi::c_void,
                operation: *const u16,
                file: *const u16,
                parameters: *const u16,
                directory: *const u16,
                show_cmd: i32,
            ) -> isize;
        }
        let op: Vec<u16> = OsStr::new("open").encode_wide().chain(once(0)).collect();
        let target: Vec<u16> = OsStr::new(trimmed).encode_wide().chain(once(0)).collect();
        let rc = unsafe { ShellExecuteW(std::ptr::null_mut(), op.as_ptr(), target.as_ptr(), null(), null(), 5) };
        if rc <= 32 {
            return Err(format!("调用系统浏览器失败 (code {rc})"));
        }
        Ok(())
    }

    #[cfg(not(target_os = "windows"))]
    {
        let _ = trimmed;
        Err("仅支持在 Windows 桌面打开外部链接".to_string())
    }
}
