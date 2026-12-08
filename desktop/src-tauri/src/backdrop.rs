use tauri::WebviewWindow;

use crate::state::AppearanceSettings;

#[cfg(target_os = "windows")]
mod win_lock {
    use std::collections::HashSet;
    use std::ffi::c_void;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::{Mutex, OnceLock};
    use tauri::WebviewWindow;

    type Hwnd = *mut c_void;
    type Hmonitor = *mut c_void;
    type SubclassProc = unsafe extern "system" fn(Hwnd, u32, usize, isize, usize, usize) -> isize;

    const WM_NCDESTROY: u32 = 0x0082;
    const WM_NCACTIVATE: u32 = 0x0086;
    const WM_HOTKEY: u32 = 0x0312;
    const SUBCLASS_ID: usize = 0x544B_0001;

    const DWMWA_USE_IMMERSIVE_DARK_MODE: u32 = 20;
    const DWMWA_WINDOW_CORNER_PREFERENCE: u32 = 33;
    const DWMWA_SYSTEMBACKDROP_TYPE: u32 = 38;

    const DWMWCP_ROUND: u32 = 2;
    const DWMSBT_NONE: u32 = 1;
    const DWMSBT_MAINWINDOW: u32 = 2;
    const DWMSBT_TRANSIENTWINDOW: u32 = 3;
    const DWMSBT_TABBEDWINDOW: u32 = 4;
    const MONITOR_DEFAULTTONEAREST: u32 = 2;
    const SWP_NOSIZE: u32 = 0x0001;
    const SWP_NOZORDER: u32 = 0x0004;
    const SWP_NOACTIVATE: u32 = 0x0010;

    #[repr(C)]
    struct Margins {
        left: i32,
        right: i32,
        top: i32,
        bottom: i32,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct Point {
        x: i32,
        y: i32,
    }

    #[repr(C)]
    #[derive(Clone, Copy)]
    struct Rect {
        left: i32,
        top: i32,
        right: i32,
        bottom: i32,
    }

    #[repr(C)]
    struct MonitorInfo {
        cb_size: u32,
        rc_monitor: Rect,
        rc_work: Rect,
        dw_flags: u32,
    }

    #[link(name = "comctl32")]
    extern "system" {
        fn SetWindowSubclass(hwnd: Hwnd, pfn: SubclassProc, uid: usize, data: usize) -> i32;
        fn RemoveWindowSubclass(hwnd: Hwnd, pfn: SubclassProc, uid: usize) -> i32;
        fn DefSubclassProc(hwnd: Hwnd, u_msg: u32, w_param: usize, l_param: isize) -> isize;
    }

    #[link(name = "user32")]
    extern "system" {
        fn DefWindowProcW(hwnd: Hwnd, msg: u32, w_param: usize, l_param: isize) -> isize;
        fn SendMessageW(hwnd: Hwnd, msg: u32, w_param: usize, l_param: isize) -> isize;
        fn GetForegroundWindow() -> Hwnd;
        fn SetForegroundWindow(hwnd: Hwnd) -> i32;
        fn GetCursorPos(lp_point: *mut Point) -> i32;
        fn GetWindowRect(hwnd: Hwnd, lp_rect: *mut Rect) -> i32;
        fn SetWindowPos(hwnd: Hwnd, after: Hwnd, x: i32, y: i32, cx: i32, cy: i32, flags: u32) -> i32;
        fn MonitorFromPoint(pt: Point, dw_flags: u32) -> Hmonitor;
        fn GetMonitorInfoW(hmon: Hmonitor, lpmi: *mut MonitorInfo) -> i32;
    }

    #[link(name = "dwmapi")]
    extern "system" {
        fn DwmSetWindowAttribute(hwnd: Hwnd, attr: u32, pv: *const c_void, cb: u32) -> i32;
        fn DwmExtendFrameIntoClientArea(hwnd: Hwnd, p_mar_inset: *const Margins) -> i32;
    }

    static LOCK_GLASS_UNFOCUSED: AtomicBool = AtomicBool::new(true);
    static SUBCLASSED_HWNDS: OnceLock<Mutex<HashSet<usize>>> = OnceLock::new();
    static HOTKEY_CALLBACK: OnceLock<Box<dyn Fn() + Send + Sync>> = OnceLock::new();

    pub fn set_hotkey_callback(cb: Box<dyn Fn() + Send + Sync>) {
        let _ = HOTKEY_CALLBACK.set(cb);
    }

    unsafe extern "system" fn backdrop_subclass_proc(
        hwnd: Hwnd,
        msg: u32,
        w_param: usize,
        l_param: isize,
        _uid_subclass: usize,
        _dw_ref_data: usize,
    ) -> isize {
        if msg == WM_NCDESTROY {
            let _ = RemoveWindowSubclass(hwnd, backdrop_subclass_proc, SUBCLASS_ID);
            if let Some(set) = SUBCLASSED_HWNDS.get() {
                if let Ok(mut g) = set.lock() {
                    g.remove(&(hwnd as usize));
                }
            }
            return DefSubclassProc(hwnd, msg, w_param, l_param);
        }
        if msg == WM_HOTKEY && w_param == (crate::hotkey::HOTKEY_ID as usize) {
            if let Some(cb) = HOTKEY_CALLBACK.get() {
                cb();
            }
            return 0;
        }
        if msg == WM_NCACTIVATE && w_param == 0 && LOCK_GLASS_UNFOCUSED.load(Ordering::Relaxed) {
            return DefWindowProcW(hwnd, WM_NCACTIVATE, 1, l_param);
        }
        DefSubclassProc(hwnd, msg, w_param, l_param)
    }

    pub fn position_near_cursor_and_focus(win: &WebviewWindow) {
        let Ok(hwnd_raw) = win.hwnd() else { return };
        let hwnd = hwnd_raw.0 as Hwnd;
        unsafe {
            let mut pt = Point { x: 0, y: 0 };
            let mut wr = Rect { left: 0, top: 0, right: 360, bottom: 460 };
            if GetCursorPos(&mut pt) != 0 && GetWindowRect(hwnd, &mut wr) != 0 {
                let w = (wr.right - wr.left).max(280);
                let h = (wr.bottom - wr.top).max(240);
                let mut x = pt.x - w / 2;
                let mut y = pt.y + 18;
                let hmon = MonitorFromPoint(pt, MONITOR_DEFAULTTONEAREST);
                if !hmon.is_null() {
                    let mut mi = MonitorInfo {
                        cb_size: std::mem::size_of::<MonitorInfo>() as u32,
                        rc_monitor: Rect { left: 0, top: 0, right: 0, bottom: 0 },
                        rc_work: Rect { left: 0, top: 0, right: 0, bottom: 0 },
                        dw_flags: 0,
                    };
                    if GetMonitorInfoW(hmon, &mut mi) != 0 {
                        let work = mi.rc_work;
                        if y + h > work.bottom - 12 {
                            y = pt.y - h - 18;
                        }
                        x = x.clamp(work.left + 12, (work.right - w - 12).max(work.left + 12));
                        y = y.clamp(work.top + 12, (work.bottom - h - 12).max(work.top + 12));
                    }
                }
                let _ = SetWindowPos(hwnd, std::ptr::null_mut(), x, y, 0, 0, SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
            }
            let _ = SetForegroundWindow(hwnd);
        }
    }

    pub fn apply(win: &WebviewWindow, cfg: &crate::state::AppearanceSettings) {
        let Ok(hwnd_raw) = win.hwnd() else { return };
        let hwnd = hwnd_raw.0 as Hwnd;

        let is_glass = matches!(cfg.backdrop.as_str(), "mica" | "mica_alt" | "acrylic");
        let should_lock = is_glass && cfg.keep_glass_unfocused;
        LOCK_GLASS_UNFOCUSED.store(should_lock, Ordering::SeqCst);

        unsafe {
            let set = SUBCLASSED_HWNDS.get_or_init(|| Mutex::new(HashSet::new()));
            if let Ok(mut g) = set.lock() {
                if g.insert(hwnd as usize) {
                    let _ = SetWindowSubclass(hwnd, backdrop_subclass_proc, SUBCLASS_ID, 0);
                }
            }

            let corner = DWMWCP_ROUND;
            let _ = DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, (&corner as *const u32).cast(), 4);

            if cfg.color_mode == "dark" || cfg.color_mode == "light" {
                let dark: u32 = if cfg.color_mode == "dark" { 1 } else { 0 };
                let _ = DwmSetWindowAttribute(hwnd, DWMWA_USE_IMMERSIVE_DARK_MODE, (&dark as *const u32).cast(), 4);
            }

            let margins = Margins { left: -1, right: -1, top: -1, bottom: -1 };
            let _ = DwmExtendFrameIntoClientArea(hwnd, &margins);

            let backdrop_val = match cfg.backdrop.as_str() {
                "mica" => DWMSBT_MAINWINDOW,
                "mica_alt" => DWMSBT_TABBEDWINDOW,
                "acrylic" => DWMSBT_TRANSIENTWINDOW,
                _ => DWMSBT_NONE,
            };
            let hr = DwmSetWindowAttribute(hwnd, DWMWA_SYSTEMBACKDROP_TYPE, (&backdrop_val as *const u32).cast(), 4);
            if hr != 0 && is_glass {
                let dark_opt = match cfg.color_mode.as_str() {
                    "dark" => Some(true),
                    "light" => Some(false),
                    _ => None,
                };
                match cfg.backdrop.as_str() {
                    "mica" => { let _ = window_vibrancy::apply_mica(win, dark_opt); }
                    "mica_alt" => { let _ = window_vibrancy::apply_tabbed(win, dark_opt).or_else(|_| window_vibrancy::apply_mica(win, dark_opt)); }
                    "acrylic" => {
                        let alpha = (cfg.glass_intensity.clamp(0.1, 1.0) * 140.0) as u8;
                        let tint = if dark_opt.unwrap_or(true) { (20, 22, 27, alpha) } else { (245, 247, 252, alpha) };
                        let _ = window_vibrancy::apply_acrylic(win, Some(tint));
                    }
                    _ => {}
                }
            }

            if should_lock {
                let _ = SendMessageW(hwnd, WM_NCACTIVATE, 1, 0);
            } else {
                let active_now = if GetForegroundWindow() == hwnd { 1 } else { 0 };
                let _ = SendMessageW(hwnd, WM_NCACTIVATE, active_now, 0);
            }
        }
    }
}

pub fn apply_window_backdrop(win: &WebviewWindow, cfg: &AppearanceSettings) {
    #[cfg(target_os = "windows")]
    win_lock::apply(win, cfg);
    #[cfg(not(target_os = "windows"))]
    let _ = (win, cfg);
}

pub fn set_hotkey_callback(cb: Box<dyn Fn() + Send + Sync>) {
    #[cfg(target_os = "windows")]
    win_lock::set_hotkey_callback(cb);
    #[cfg(not(target_os = "windows"))]
    let _ = cb;
}

pub fn position_quick_near_cursor(win: &WebviewWindow) {
    #[cfg(target_os = "windows")]
    win_lock::position_near_cursor_and_focus(win);
    #[cfg(not(target_os = "windows"))]
    let _ = win;
}
