//! In-app streaming ZIP downloader, CRC32/SHA256 verifier, and Windows hot-swap self-updater.

use std::fs;
use std::io::Read;
use std::process::Command;
use std::time::{Duration, Instant};

use flate2::read::DeflateDecoder;
use serde::Serialize;
use sha2::{Digest, Sha256};
use tauri::{AppHandle, Emitter, Manager};

const MIN_VALID_EXE_BYTES: usize = 1_000_000;
const MAX_UPDATE_ZIP_BYTES: usize = 80 * 1024 * 1024;

#[derive(Clone, Serialize)]
pub struct UpdateProgressPayload {
    pub phase: String, // "downloading" | "extracting" | "restarting"
    pub downloaded_bytes: u64,
    pub total_bytes: i64,
}

pub fn cleanup_old_binaries() {
    if let Ok(exe) = std::env::current_exe() {
        let _ = fs::remove_file(exe.with_extension("exe.old"));
        let _ = fs::remove_file(exe.with_extension("exe.new"));
        if let Some(dir) = exe.parent() {
            let _ = fs::remove_file(dir.join("WebView2Loader.dll.old"));
        }
    }
}

pub fn is_allowed_update_url(url: &str) -> bool {
    let u = url.trim();
    u.starts_with("https://github.com/")
        || u.starts_with("https://objects.githubusercontent.com/")
        || u.starts_with("https://release-assets.githubusercontent.com/")
        || u.starts_with("https://gh-proxy.com/https://github.com/")
        || u.starts_with("https://hk.gh-proxy.com/https://github.com/")
}

pub fn extract_expected_sha256(release_notes: &str, file_name: &str) -> Option<String> {
    let target_lower = file_name.to_ascii_lowercase();
    for line in release_notes.lines() {
        let trimmed = line.trim();
        if trimmed.len() < 66 {
            continue;
        }
        let mut parts = trimmed.split_whitespace();
        let Some(hash_part) = parts.next() else { continue };
        let Some(name_part) = parts.next() else { continue };
        let clean_name = name_part.trim_start_matches('*').to_ascii_lowercase();
        if hash_part.len() == 64
            && hash_part.chars().all(|c| c.is_ascii_hexdigit())
            && clean_name == target_lower
        {
            return Some(hash_part.to_ascii_lowercase());
        }
    }
    None
}

fn crc32_ieee(data: &[u8]) -> u32 {
    let mut crc: u32 = 0xFFFF_FFFF;
    for &b in data {
        crc ^= b as u32;
        for _ in 0..8 {
            if (crc & 1) != 0 {
                crc = (crc >> 1) ^ 0xEDB8_8320;
            } else {
                crc >>= 1;
            }
        }
    }
    !crc
}

fn rd_u16(b: &[u8], off: usize) -> Result<u16, String> {
    let s = b.get(off..off + 2).ok_or_else(|| "ZIP 结构越界".to_string())?;
    Ok(u16::from_le_bytes([s[0], s[1]]))
}

fn rd_u32(b: &[u8], off: usize) -> Result<u32, String> {
    let s = b.get(off..off + 4).ok_or_else(|| "ZIP 结构越界".to_string())?;
    Ok(u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
}

pub fn extract_entry_from_zip(zip_bytes: &[u8], wanted_filename: &str) -> Result<Vec<u8>, String> {
    if zip_bytes.len() < 22 || &zip_bytes[0..4] != b"PK\x03\x04" {
        return Err("下载文件不是有效的 ZIP 压缩包（可能镜像站返回了错误页），请尝试切换镜像线路".to_string());
    }
    let min_eocd = zip_bytes.len().saturating_sub(65_557);
    let mut eocd_pos = None;
    for i in (min_eocd..=zip_bytes.len() - 22).rev() {
        if &zip_bytes[i..i + 4] == b"PK\x05\x06" {
            eocd_pos = Some(i);
            break;
        }
    }
    let eocd = eocd_pos.ok_or_else(|| "未找到 ZIP 目录尾记录 (EOCD)".to_string())?;
    let total_entries = rd_u16(zip_bytes, eocd + 10)? as usize;
    let cd_offset = rd_u32(zip_bytes, eocd + 16)? as usize;

    let wanted_lower = wanted_filename.to_ascii_lowercase();
    let mut pos = cd_offset;
    for _ in 0..total_entries {
        if zip_bytes.get(pos..pos + 4) != Some(b"PK\x01\x02") {
            return Err("ZIP 中央目录签名无效".to_string());
        }
        let method = rd_u16(zip_bytes, pos + 10)?;
        let expected_crc = rd_u32(zip_bytes, pos + 16)?;
        let comp_size = rd_u32(zip_bytes, pos + 20)? as usize;
        let uncomp_size = rd_u32(zip_bytes, pos + 24)? as usize;
        let name_len = rd_u16(zip_bytes, pos + 28)? as usize;
        let extra_len = rd_u16(zip_bytes, pos + 30)? as usize;
        let comment_len = rd_u16(zip_bytes, pos + 32)? as usize;
        let local_off = rd_u32(zip_bytes, pos + 42)? as usize;

        let name_bytes = zip_bytes
            .get(pos + 46..pos + 46 + name_len)
            .ok_or_else(|| "ZIP 文件名越界".to_string())?;
        let entry_name = String::from_utf8_lossy(name_bytes);
        let base_name = entry_name.rsplit(['/', '\\']).next().unwrap_or(&entry_name);

        if base_name.to_ascii_lowercase() == wanted_lower {
            if zip_bytes.get(local_off..local_off + 4) != Some(b"PK\x03\x04") {
                return Err("ZIP 本地文件头签名无效".to_string());
            }
            let l_name = rd_u16(zip_bytes, local_off + 26)? as usize;
            let l_extra = rd_u16(zip_bytes, local_off + 28)? as usize;
            let data_start = local_off + 30 + l_name + l_extra;
            let comp_slice = zip_bytes
                .get(data_start..data_start + comp_size)
                .ok_or_else(|| "ZIP 压缩数据越界".to_string())?;

            let out = match method {
                0 => comp_slice.to_vec(),
                8 => {
                    let mut dec = DeflateDecoder::new(comp_slice);
                    let mut buf = Vec::with_capacity(uncomp_size);
                    dec.read_to_end(&mut buf).map_err(|e| format!("解压更新包失败: {e}"))?;
                    buf
                }
                _ => return Err(format!("不支持的 ZIP 压缩算法 ({method})")),
            };
            if out.len() != uncomp_size {
                return Err("解压后文件大小不匹配".to_string());
            }
            if crc32_ieee(&out) != expected_crc {
                return Err("解压后 CRC32 校验失败，更新包可能损坏".to_string());
            }
            return Ok(out);
        }
        pos += 46 + name_len + extra_len + comment_len;
    }
    Err(format!("更新压缩包中未找到 {wanted_filename}"))
}

pub fn download_and_hotswap(
    app: AppHandle,
    download_url: String,
    latest_version: String,
    release_notes: String,
) -> Result<(), String> {
    if !is_allowed_update_url(&download_url) {
        return Err("仅允许从官方 GitHub 或内置镜像站下载更新包".to_string());
    }

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(12))
        .timeout_read(Duration::from_secs(180))
        .build();

    let resp = agent
        .get(download_url.trim())
        .set("User-Agent", "TokiKey-Desktop-Updater")
        .set("Accept", "application/octet-stream, */*")
        .call()
        .map_err(|e| format!("下载更新包连接失败: {e}"))?;

    let total_bytes: i64 = resp
        .header("Content-Length")
        .and_then(|s| s.parse::<i64>().ok())
        .unwrap_or(-1);

    let mut reader = resp.into_reader();
    let mut zip_buf: Vec<u8> = Vec::with_capacity(
        if total_bytes > 0 && (total_bytes as usize) <= MAX_UPDATE_ZIP_BYTES {
            total_bytes as usize
        } else {
            4 * 1024 * 1024
        },
    );
    let mut hasher = Sha256::new();
    let mut chunk = [0u8; 32 * 1024];
    let mut last_emit = Instant::now() - Duration::from_secs(1);

    loop {
        let n = reader
            .read(&mut chunk)
            .map_err(|e| format!("下载中断: {e}"))?;
        if n == 0 {
            break;
        }
        if zip_buf.len() + n > MAX_UPDATE_ZIP_BYTES {
            return Err("更新包体积超出安全上限 (80 MB)".to_string());
        }
        zip_buf.extend_from_slice(&chunk[..n]);
        hasher.update(&chunk[..n]);

        if last_emit.elapsed() >= Duration::from_millis(80) {
            last_emit = Instant::now();
            let _ = app.emit_to(
                "main",
                "update-download-progress",
                UpdateProgressPayload {
                    phase: "downloading".to_string(),
                    downloaded_bytes: zip_buf.len() as u64,
                    total_bytes,
                },
            );
        }
    }

    let _ = app.emit_to(
        "main",
        "update-download-progress",
        UpdateProgressPayload {
            phase: "extracting".to_string(),
            downloaded_bytes: zip_buf.len() as u64,
            total_bytes,
        },
    );

    let ver_clean = latest_version.trim().trim_start_matches(['v', 'V']);
    let zip_filename = format!("tokikey-desktop-windows-x64-v{ver_clean}.zip");
    if let Some(expected_sha) = extract_expected_sha256(&release_notes, &zip_filename) {
        let digest = hasher.finalize();
        let actual_sha: String = digest.iter().map(|b| format!("{b:02x}")).collect();
        if actual_sha != expected_sha {
            return Err("更新压缩包 SHA-256 校验不一致，已终止覆盖安装".to_string());
        }
    }

    let new_exe_bytes = extract_entry_from_zip(&zip_buf, "tokikey-desktop.exe")?;
    if new_exe_bytes.len() < MIN_VALID_EXE_BYTES || &new_exe_bytes[0..2] != b"MZ" {
        return Err("解压出的 tokikey-desktop.exe 不是有效的 Windows 可执行程序".to_string());
    }

    let cur_exe = std::env::current_exe().map_err(|e| format!("无法获取当前程序路径: {e}"))?;
    let new_tmp = cur_exe.with_extension("exe.new");
    let old_bak = cur_exe.with_extension("exe.old");

    fs::write(&new_tmp, &new_exe_bytes).map_err(|e| format!("写入新版本临时文件失败（请检查目录写权限）: {e}"))?;
    let _ = fs::remove_file(&old_bak);

    fs::rename(&cur_exe, &old_bak).map_err(|e| {
        let _ = fs::remove_file(&new_tmp);
        format!("重命名当前运行程序失败: {e}")
    })?;

    if let Err(e) = fs::rename(&new_tmp, &cur_exe) {
        let _ = fs::rename(&old_bak, &cur_exe);
        let _ = fs::remove_file(&new_tmp);
        return Err(format!("替换新版本可执行文件失败，已自动回滚: {e}"));
    }

    // Extract WebView2Loader.dll only if missing alongside exe
    if let Some(dir) = cur_exe.parent() {
        let dll_path = dir.join("WebView2Loader.dll");
        if !dll_path.exists() {
            if let Ok(dll_bytes) = extract_entry_from_zip(&zip_buf, "WebView2Loader.dll") {
                let _ = fs::write(&dll_path, &dll_bytes);
            }
        }
    }

    let _ = app.emit_to(
        "main",
        "update-download-progress",
        UpdateProgressPayload {
            phase: "restarting".to_string(),
            downloaded_bytes: zip_buf.len() as u64,
            total_bytes,
        },
    );

    if let Some(win) = app.get_webview_window("main") {
        if let Ok(hwnd) = win.hwnd() {
            crate::hotkey::unregister(hwnd.0 as _);
        }
    }

    Command::new(&cur_exe)
        .spawn()
        .map_err(|e| format!("已更新文件，但自动重启新版本失败，请手动重新打开程序: {e}"))?;

    std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(180));
        app.exit(0);
    });
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::write::DeflateEncoder;
    use flate2::Compression;
    use std::io::Write;

    #[test]
    fn test_sha256_extraction_and_url_allowlist() {
        let notes = "### SHA-256\n0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  tokikey-desktop-windows-x64-v1.7.0.zip\n";
        assert_eq!(
            extract_expected_sha256(notes, "tokikey-desktop-windows-x64-v1.7.0.zip").as_deref(),
            Some("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef")
        );
        assert!(is_allowed_update_url("https://gh-proxy.com/https://github.com/Creeper-OF/TokiKey/releases/download/v1.7.0/a.zip"));
        assert!(is_allowed_update_url("https://hk.gh-proxy.com/https://github.com/Creeper-OF/TokiKey/releases/download/v1.7.0/a.zip"));
        assert!(!is_allowed_update_url("https://evil.example.com/a.zip"));
    }

    #[test]
    fn test_extract_deflated_entry_from_zip() {
        let payload = b"MZ_FAKE_PE_BINARY_FOR_ZIP_ROUNDTRIP_TEST_1234567890";
        let crc = crc32_ieee(payload);
        let mut enc = DeflateEncoder::new(Vec::new(), Compression::default());
        enc.write_all(payload).unwrap();
        let comp = enc.finish().unwrap();

        let name = b"tokikey-desktop.exe";
        let mut z = Vec::new();
        // Local File Header
        z.extend_from_slice(b"PK\x03\x04");
        z.extend_from_slice(&20u16.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&8u16.to_le_bytes());
        z.extend_from_slice(&0u32.to_le_bytes());
        z.extend_from_slice(&crc.to_le_bytes());
        z.extend_from_slice(&(comp.len() as u32).to_le_bytes());
        z.extend_from_slice(&(payload.len() as u32).to_le_bytes());
        z.extend_from_slice(&(name.len() as u16).to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(name);
        z.extend_from_slice(&comp);

        let cd_off = z.len() as u32;
        // Central Directory Header
        z.extend_from_slice(b"PK\x01\x02");
        z.extend_from_slice(&20u16.to_le_bytes());
        z.extend_from_slice(&20u16.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&8u16.to_le_bytes());
        z.extend_from_slice(&0u32.to_le_bytes());
        z.extend_from_slice(&crc.to_le_bytes());
        z.extend_from_slice(&(comp.len() as u32).to_le_bytes());
        z.extend_from_slice(&(payload.len() as u32).to_le_bytes());
        z.extend_from_slice(&(name.len() as u16).to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&0u32.to_le_bytes());
        z.extend_from_slice(&0u32.to_le_bytes());
        z.extend_from_slice(name);

        let cd_size = (z.len() as u32) - cd_off;
        // EOCD
        z.extend_from_slice(b"PK\x05\x06");
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());
        z.extend_from_slice(&1u16.to_le_bytes());
        z.extend_from_slice(&1u16.to_le_bytes());
        z.extend_from_slice(&cd_size.to_le_bytes());
        z.extend_from_slice(&cd_off.to_le_bytes());
        z.extend_from_slice(&0u16.to_le_bytes());

        let out = extract_entry_from_zip(&z, "tokikey-desktop.exe").unwrap();
        assert_eq!(out, payload);
    }
}
