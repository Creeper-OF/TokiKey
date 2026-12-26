use std::time::Duration;

use serde::{Deserialize, Serialize};

pub const RELEASES_PAGE_URL: &str = "https://github.com/Creeper-OF/TokiKey/releases";
const LATEST_API_URL: &str = "https://api.github.com/repos/Creeper-OF/TokiKey/releases/latest";
const RELEASES_ATOM_URL: &str = "https://github.com/Creeper-OF/TokiKey/releases.atom";

const MIRROR_1_PREFIX: &str = "https://gh-proxy.com/";
const MIRROR_2_PREFIX: &str = "https://hk.gh-proxy.com/";

#[derive(Debug, Clone, Serialize)]
pub struct UpdateCheckResult {
    pub current_version: String,
    pub latest_version: String,
    pub has_update: bool,
    pub release_url: String,
    pub download_url: String,
    pub release_notes: String,
    pub published_at: String,
    pub channel: String,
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

pub fn normalize_channel(ch: &str) -> &'static str {
    match ch.trim().to_ascii_lowercase().as_str() {
        "mirror1" => "mirror1",
        "mirror2" => "mirror2",
        _ => "direct",
    }
}

pub fn apply_mirror(channel: &str, raw_url: &str) -> String {
    let prefix = match normalize_channel(channel) {
        "mirror1" => MIRROR_1_PREFIX,
        "mirror2" => MIRROR_2_PREFIX,
        _ => "",
    };
    let clean = raw_url.trim();
    if prefix.is_empty() || clean.is_empty() || clean.starts_with(prefix) {
        clean.to_string()
    } else {
        format!("{prefix}{clean}")
    }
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

fn parse_releases_atom(xml: &str, cur: &str, ch: &str) -> Result<UpdateCheckResult, String> {
    let entry_start = xml.find("<entry>").ok_or_else(|| "镜像站未返回有效 Release 列表".to_string())?;
    let rest = &xml[entry_start..];
    let entry_end = rest.find("</entry>").ok_or_else(|| "镜像站 Atom 条目不完整".to_string())?;
    let entry = &rest[..entry_end];

    let marker = "/releases/tag/";
    let tag_pos = entry.find(marker).ok_or_else(|| "镜像站响应中未找到版本标签".to_string())?;
    let after_marker = &entry[tag_pos + marker.len()..];
    let tag_end = after_marker
        .find(['"', '\'', '<', '?', '#'])
        .unwrap_or(after_marker.len());
    let tag = after_marker[..tag_end].trim();
    if tag.is_empty() {
        return Err("镜像站返回的版本标签为空".to_string());
    }

    let extract_tag = |name: &str| -> String {
        let open = format!("<{name}>");
        let close = format!("</{name}>");
        if let Some(s) = entry.find(&open) {
            let body = &entry[s + open.len()..];
            if let Some(e) = body.find(&close) {
                return body[..e].trim().to_string();
            }
        }
        String::new()
    };

    let latest = normalize_version(tag);
    let release_url = format!("https://github.com/Creeper-OF/TokiKey/releases/tag/{tag}");
    let raw_zip = format!(
        "https://github.com/Creeper-OF/TokiKey/releases/download/{tag}/tokikey-desktop-windows-x64-{tag}.zip"
    );

    Ok(UpdateCheckResult {
        current_version: normalize_version(cur),
        latest_version: latest.clone(),
        has_update: is_newer_version(&latest, cur),
        release_url,
        download_url: apply_mirror(ch, &raw_zip),
        release_notes: extract_tag("title"),
        published_at: extract_tag("updated"),
        channel: normalize_channel(ch).to_string(),
    })
}

pub fn check_github_update(channel: &str) -> Result<UpdateCheckResult, String> {
    let cur = current_app_version();
    let ch = normalize_channel(channel);
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(8))
        .build();

    let api_url = apply_mirror(ch, LATEST_API_URL);
    let api_try: Result<UpdateCheckResult, String> = (|| {
        let resp = agent
            .get(&api_url)
            .set("Accept", "application/vnd.github+json")
            .set("User-Agent", &format!("TokiKey-Desktop/{cur}"))
            .call()
            .map_err(|e| format!("连接更新源失败: {e}"))?;
        let rel: GhRelease = resp
            .into_json()
            .map_err(|e| format!("解析 Release 响应失败: {e}"))?;
        let latest = normalize_version(&rel.tag_name);
        let release_url = if rel.html_url.trim().is_empty() {
            RELEASES_PAGE_URL.to_string()
        } else {
            rel.html_url.trim().to_string()
        };
        let raw_dl = rel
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
            download_url: apply_mirror(ch, &raw_dl),
            release_notes: rel.body.trim().to_string(),
            published_at: rel.published_at.trim().to_string(),
            channel: ch.to_string(),
        })
    })();

    if api_try.is_ok() {
        return api_try;
    }

    if ch != "direct" {
        let atom_url = apply_mirror(ch, RELEASES_ATOM_URL);
        if let Ok(resp) = agent
            .get(&atom_url)
            .set("Accept", "application/atom+xml, application/xml, */*")
            .set("User-Agent", &format!("TokiKey-Desktop/{cur}"))
            .call()
        {
            if let Ok(xml) = resp.into_string() {
                if let Ok(parsed) = parse_releases_atom(&xml, cur, ch) {
                    return Ok(parsed);
                }
            }
        }
    }

    api_try
}

pub fn open_github_url(url: &str) -> Result<(), String> {
    let trimmed = url.trim();
    let allowed = trimmed.starts_with("https://github.com/")
        || trimmed.starts_with("https://objects.githubusercontent.com/")
        || trimmed.starts_with("https://release-assets.githubusercontent.com/")
        || trimmed.starts_with("https://gh-proxy.com/https://github.com/")
        || trimmed.starts_with("https://hk.gh-proxy.com/https://github.com/");
    if !allowed {
        return Err("仅允许打开官方 GitHub 或内置镜像站发布链接".to_string());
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
