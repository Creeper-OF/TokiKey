#[cfg(target_os = "windows")]
mod imp {
    use std::ffi::c_void;

    pub type Hwnd = *mut c_void;
    pub const HOTKEY_ID: i32 = 0x544B;

    const MOD_ALT: u32 = 0x0001;
    const MOD_CONTROL: u32 = 0x0002;
    const MOD_SHIFT: u32 = 0x0004;
    const MOD_WIN: u32 = 0x0008;
    const MOD_NOREPEAT: u32 = 0x4000;

    #[link(name = "user32")]
    extern "system" {
        fn RegisterHotKey(hwnd: Hwnd, id: i32, fs_modifiers: u32, vk: u32) -> i32;
        fn UnregisterHotKey(hwnd: Hwnd, id: i32) -> i32;
    }

    pub fn parse_hotkey(combo: &str) -> Result<(u32, u32, String), String> {
        let mut mods = 0u32;
        let mut mod_labels: Vec<&str> = Vec::new();
        let mut key_vk: Option<u32> = None;
        let mut key_label = String::new();

        for raw in combo.split('+') {
            let tok = raw.trim();
            if tok.is_empty() {
                continue;
            }
            match tok.to_ascii_lowercase().as_str() {
                "ctrl" | "control" => {
                    if mods & MOD_CONTROL == 0 {
                        mods |= MOD_CONTROL;
                        mod_labels.push("Ctrl");
                    }
                }
                "alt" => {
                    if mods & MOD_ALT == 0 {
                        mods |= MOD_ALT;
                        mod_labels.push("Alt");
                    }
                }
                "shift" => {
                    if mods & MOD_SHIFT == 0 {
                        mods |= MOD_SHIFT;
                        mod_labels.push("Shift");
                    }
                }
                "win" | "super" | "meta" => {
                    if mods & MOD_WIN == 0 {
                        mods |= MOD_WIN;
                        mod_labels.push("Win");
                    }
                }
                other => {
                    let (vk, canon) = parse_vk(other)?;
                    key_vk = Some(vk);
                    key_label = canon;
                }
            }
        }

        let vk = key_vk.ok_or_else(|| "快捷键缺少主键（例如 Alt+Shift+K 或 Ctrl+Alt+T）".to_string())?;
        if mods == 0 && !(0x70..=0x7B).contains(&vk) {
            return Err("普通按键必须搭配 Ctrl / Alt / Shift / Win 修饰键，或单独使用 F1-F12".to_string());
        }
        mod_labels.push(&key_label);
        Ok((mods, vk, mod_labels.join("+")))
    }

    fn parse_vk(s: &str) -> Result<(u32, String), String> {
        if s.len() == 1 {
            let b = s.as_bytes()[0].to_ascii_uppercase();
            if b.is_ascii_uppercase() || b.is_ascii_digit() {
                return Ok((u32::from(b), (b as char).to_string()));
            }
        }
        match s {
            "space" => Ok((0x20, "Space".into())),
            "tab" => Ok((0x09, "Tab".into())),
            "enter" | "return" => Ok((0x0D, "Enter".into())),
            "f1" => Ok((0x70, "F1".into())),
            "f2" => Ok((0x71, "F2".into())),
            "f3" => Ok((0x72, "F3".into())),
            "f4" => Ok((0x73, "F4".into())),
            "f5" => Ok((0x74, "F5".into())),
            "f6" => Ok((0x75, "F6".into())),
            "f7" => Ok((0x76, "F7".into())),
            "f8" => Ok((0x77, "F8".into())),
            "f9" => Ok((0x78, "F9".into())),
            "f10" => Ok((0x79, "F10".into())),
            "f11" => Ok((0x7A, "F11".into())),
            "f12" => Ok((0x7B, "F12".into())),
            "`" | "backquote" => Ok((0xC0, "`".into())),
            "-" | "minus" => Ok((0xBD, "-".into())),
            "=" | "equal" => Ok((0xBB, "=".into())),
            "[" => Ok((0xDB, "[".into())),
            "]" => Ok((0xDD, "]".into())),
            ";" => Ok((0xBA, ";".into())),
            "'" => Ok((0xDE, "'".into())),
            "," => Ok((0xBC, ",".into())),
            "." => Ok((0xBE, ".".into())),
            "/" => Ok((0xBF, "/".into())),
            other => Err(format!("不支持的按键：{other}")),
        }
    }

    pub fn register(hwnd: Hwnd, combo: &str) -> Result<String, String> {
        let trimmed = combo.trim();
        unsafe {
            let _ = UnregisterHotKey(hwnd, HOTKEY_ID);
        }
        if trimmed.is_empty() {
            return Ok(String::new());
        }
        let (mods, vk, canonical) = parse_hotkey(trimmed)?;
        let ok = unsafe { RegisterHotKey(hwnd, HOTKEY_ID, mods | MOD_NOREPEAT, vk) };
        if ok == 0 {
            return Err(format!("快捷键 {canonical} 已被系统或其他程序占用，请换一个组合"));
        }
        Ok(canonical)
    }

    pub fn unregister(hwnd: Hwnd) {
        unsafe {
            let _ = UnregisterHotKey(hwnd, HOTKEY_ID);
        }
    }
}

#[cfg(target_os = "windows")]
pub use imp::{register, unregister, HOTKEY_ID};

#[cfg(not(target_os = "windows"))]
pub const HOTKEY_ID: i32 = 0x544B;

#[cfg(not(target_os = "windows"))]
pub fn register(_hwnd: *mut std::ffi::c_void, combo: &str) -> Result<String, String> {
    Ok(combo.trim().to_string())
}

#[cfg(not(target_os = "windows"))]
pub fn unregister(_hwnd: *mut std::ffi::c_void) {}
