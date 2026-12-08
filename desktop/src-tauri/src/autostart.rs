//! Windows per-user autostart via HKCU\Software\Microsoft\Windows\CurrentVersion\Run
//! Uses Win32 Wide (UTF-16) Registry APIs so CJK / spaced executable paths work reliably.

#[cfg(target_os = "windows")]
mod imp {
    use std::ffi::OsStr;
    use std::iter::once;
    use std::os::windows::ffi::OsStrExt;
    use std::ptr::{null, null_mut};

    type HKEY = *mut std::ffi::c_void;
    type DWORD = u32;
    type LONG = i32;

    const HKEY_CURRENT_USER: HKEY = 0x8000_0001usize as HKEY;
    const KEY_READ: DWORD = 0x0002_0019;
    const KEY_SET_VALUE: DWORD = 0x0000_0002;
    const REG_SZ: DWORD = 1;
    const ERROR_SUCCESS: LONG = 0;
    const ERROR_FILE_NOT_FOUND: LONG = 2;

    const RUN_SUBKEY: &str = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";
    const VALUE_NAME: &str = "TokiKey";

    #[link(name = "advapi32")]
    extern "system" {
        fn RegOpenKeyExW(
            hkey: HKEY,
            subkey: *const u16,
            options: DWORD,
            sam_desired: DWORD,
            result: *mut HKEY,
        ) -> LONG;
        fn RegQueryValueExW(
            hkey: HKEY,
            value_name: *const u16,
            reserved: *mut DWORD,
            value_type: *mut DWORD,
            data: *mut u8,
            cb_data: *mut DWORD,
        ) -> LONG;
        fn RegSetValueExW(
            hkey: HKEY,
            value_name: *const u16,
            reserved: DWORD,
            value_type: DWORD,
            data: *const u8,
            cb_data: DWORD,
        ) -> LONG;
        fn RegDeleteValueW(hkey: HKEY, value_name: *const u16) -> LONG;
        fn RegCloseKey(hkey: HKEY) -> LONG;
    }

    fn to_wide(s: &str) -> Vec<u16> {
        OsStr::new(s).encode_wide().chain(once(0)).collect()
    }

    pub fn is_enabled() -> bool {
        let subkey = to_wide(RUN_SUBKEY);
        let name = to_wide(VALUE_NAME);
        let mut hkey: HKEY = null_mut();
        unsafe {
            if RegOpenKeyExW(HKEY_CURRENT_USER, subkey.as_ptr(), 0, KEY_READ, &mut hkey) != ERROR_SUCCESS {
                return false;
            }
            let mut vtype: DWORD = 0;
            let mut size: DWORD = 0;
            let rc = RegQueryValueExW(hkey, name.as_ptr(), null_mut(), &mut vtype, null_mut(), &mut size);
            RegCloseKey(hkey);
            rc == ERROR_SUCCESS && vtype == REG_SZ && size > 2
        }
    }

    pub fn set_enabled(enable: bool) -> Result<bool, String> {
        let subkey = to_wide(RUN_SUBKEY);
        let name = to_wide(VALUE_NAME);
        let mut hkey: HKEY = null_mut();
        unsafe {
            let rc = RegOpenKeyExW(
                HKEY_CURRENT_USER,
                subkey.as_ptr(),
                0,
                KEY_SET_VALUE | KEY_READ,
                &mut hkey,
            );
            if rc != ERROR_SUCCESS {
                return Err(format!("无法打开 Windows 自启注册表项 (code {rc})"));
            }

            let res = if enable {
                let exe = std::env::current_exe().map_err(|e| format!("获取当前程序路径失败: {e}"))?;
                let cmd = format!("\"{}\" --autostart", exe.display());
                let wide = to_wide(&cmd);
                let byte_len = (wide.len() * 2) as DWORD;
                let wrc = RegSetValueExW(
                    hkey,
                    name.as_ptr(),
                    0,
                    REG_SZ,
                    wide.as_ptr() as *const u8,
                    byte_len,
                );
                if wrc != ERROR_SUCCESS {
                    Err(format!("写入开机自启失败 (code {wrc})"))
                } else {
                    Ok(true)
                }
            } else {
                let drc = RegDeleteValueW(hkey, name.as_ptr());
                if drc != ERROR_SUCCESS && drc != ERROR_FILE_NOT_FOUND {
                    Err(format!("关闭开机自启失败 (code {drc})"))
                } else {
                    Ok(false)
                }
            };

            RegCloseKey(hkey);
            let _ = null::<u16>();
            res
        }
    }
}

#[cfg(not(target_os = "windows"))]
mod imp {
    pub fn is_enabled() -> bool {
        false
    }
    pub fn set_enabled(_enable: bool) -> Result<bool, String> {
        Err("当前仅在 Windows 平台支持注册表开机自启".to_string())
    }
}

pub fn is_autostart_enabled() -> bool {
    imp::is_enabled()
}

pub fn set_autostart_enabled(enable: bool) -> Result<bool, String> {
    imp::set_enabled(enable)
}
