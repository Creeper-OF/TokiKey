#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod autostart;
mod backdrop;
mod commands;
mod hotkey;
mod qr;
mod self_update;
mod state;
mod sync;
mod update;

use std::sync::Mutex;
use std::time::{Duration, Instant};

use backdrop::{apply_window_backdrop, position_quick_near_cursor, set_hotkey_callback};
use state::{AppState, AppStateInner};
use tauri::menu::{CheckMenuItem, Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, Wry};

pub struct QuickRuntime {
    pub last_shown: Mutex<Instant>,
    pub tray_quick_item: Mutex<Option<MenuItem<Wry>>>,
    pub tray_autostart_item: Mutex<Option<CheckMenuItem<Wry>>>,
}

pub fn sync_tray_autostart(app: &AppHandle, enabled: bool) {
    if let Some(rt) = app.try_state::<QuickRuntime>() {
        if let Ok(guard) = rt.tray_autostart_item.lock() {
            if let Some(item) = guard.as_ref() {
                let _ = item.set_checked(enabled);
            }
        }
    }
    let _ = app.emit_to("main", "autostart-changed", enabled);
}

pub fn format_quick_menu_label(combo: &str) -> String {
    if combo.trim().is_empty() {
        "呼出快捷列表（未设快捷键）".to_string()
    } else {
        format!("呼出快捷列表 ({})", combo.trim())
    }
}

pub fn toggle_quick_window(app: &AppHandle) {
    let Some(quick) = app.get_webview_window("quick") else { return };
    if quick.is_visible().unwrap_or(false) {
        let _ = quick.hide();
        return;
    }

    if let Some(st) = app.try_state::<AppState>() {
        if let Ok(guard) = st.0.lock() {
            apply_window_backdrop(&quick, &guard.settings.appearance);
        }
    }
    if let Some(rt) = app.try_state::<QuickRuntime>() {
        if let Ok(mut t) = rt.last_shown.lock() {
            *t = Instant::now();
        }
    }

    let _ = quick.unminimize();
    let _ = quick.show();
    position_quick_near_cursor(&quick);
    let _ = quick.set_focus();
    let _ = app.emit_to("quick", "quick-opened", ());
}

pub fn show_main_window(app: &AppHandle) {
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
    }
}

fn main() {
    self_update::cleanup_old_binaries();
    let initial = AppStateInner::load();
    let startup_appearance = initial.settings.appearance.clone();
    let startup_hotkey = initial.settings.quick_hotkey.clone();

    tauri::Builder::default()
        .manage(AppState(Mutex::new(initial)))
        .manage(QuickRuntime {
            last_shown: Mutex::new(Instant::now() - Duration::from_secs(10)),
            tray_quick_item: Mutex::new(None),
            tray_autostart_item: Mutex::new(None),
        })
        .on_window_event(|win, event| match event {
            tauri::WindowEvent::CloseRequested { api, .. } => {
                if win.label() == "main" {
                    let close_to_tray = win
                        .app_handle()
                        .try_state::<AppState>()
                        .and_then(|s| s.0.lock().ok().map(|g| g.settings.close_to_tray))
                        .unwrap_or(true);
                    if close_to_tray {
                        api.prevent_close();
                        let _ = win.hide();
                    }
                } else if win.label() == "quick" {
                    api.prevent_close();
                    let _ = win.hide();
                }
            }
            tauri::WindowEvent::Focused(false) => {
                if win.label() == "quick" {
                    let allow_hide = win
                        .app_handle()
                        .try_state::<QuickRuntime>()
                        .and_then(|rt| rt.last_shown.lock().ok().map(|t| t.elapsed() > Duration::from_millis(220)))
                        .unwrap_or(true);
                    if allow_hide {
                        let _ = win.hide();
                    }
                }
            }
            _ => {}
        })
        .setup(move |app| {
            let app_handle = app.handle().clone();
            set_hotkey_callback(Box::new(move || {
                let h = app_handle.clone();
                let _ = h.clone().run_on_main_thread(move || toggle_quick_window(&h));
            }));

            let started_via_autostart = std::env::args().any(|a| a == "--autostart");
            if let Some(main_win) = app.get_webview_window("main") {
                apply_window_backdrop(&main_win, &startup_appearance);
                if let Ok(hwnd) = main_win.hwnd() {
                    let _ = hotkey::register(hwnd.0 as _, &startup_hotkey);
                }
                if started_via_autostart {
                    let _ = main_win.hide();
                }
            }
            if let Some(quick_win) = app.get_webview_window("quick") {
                apply_window_backdrop(&quick_win, &startup_appearance);
            }

            let startup_autostart = autostart::is_autostart_enabled();
            let show_i = MenuItem::with_id(app, "show", "显示主窗口", true, None::<&str>)?;
            let quick_i = MenuItem::with_id(app, "quick", format_quick_menu_label(&startup_hotkey), true, None::<&str>)?;
            let hotkey_i = MenuItem::with_id(app, "hotkey", "修改快捷窗口快捷键…", true, None::<&str>)?;
            let autostart_i = CheckMenuItem::with_id(app, "autostart", "开机自启", true, startup_autostart, None::<&str>)?;
            let sep = PredefinedMenuItem::separator(app)?;
            let quit_i = MenuItem::with_id(app, "quit", "退出程序", true, None::<&str>)?;
            let menu = Menu::with_items(app, &[&show_i, &quick_i, &hotkey_i, &autostart_i, &sep, &quit_i])?;

            if let Some(rt) = app.try_state::<QuickRuntime>() {
                if let Ok(mut slot) = rt.tray_quick_item.lock() {
                    *slot = Some(quick_i);
                }
                if let Ok(mut as_slot) = rt.tray_autostart_item.lock() {
                    *as_slot = Some(autostart_i);
                }
            }

            let mut tray_builder = TrayIconBuilder::new()
                .menu(&menu)
                .tooltip("时之钥 · TokiKey")
                .on_menu_event(|app, event| match event.id.as_ref() {
                    "show" => show_main_window(app),
                    "quick" => toggle_quick_window(app),
                    "hotkey" => {
                        show_main_window(app);
                        let _ = app.emit_to("main", "open-hotkey-settings", ());
                    }
                    "autostart" => {
                        let target = !autostart::is_autostart_enabled();
                        let final_state = autostart::set_autostart_enabled(target)
                            .unwrap_or_else(|_| autostart::is_autostart_enabled());
                        sync_tray_autostart(app, final_state);
                    }
                    "quit" => {
                        if let Some(win) = app.get_webview_window("main") {
                            if let Ok(hwnd) = win.hwnd() {
                                hotkey::unregister(hwnd.0 as _);
                            }
                        }
                        app.exit(0);
                    }
                    _ => {}
                })
                .on_tray_icon_event(|tray, event| {
                    if let TrayIconEvent::Click {
                        button: MouseButton::Left,
                        button_state: MouseButtonState::Up,
                        ..
                    } = event
                    {
                        show_main_window(tray.app_handle());
                    }
                });

            if let Some(icon) = app.default_window_icon() {
                tray_builder = tray_builder.icon(icon.clone());
            }
            let _ = tray_builder.build(app);
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            commands::get_bootstrap,
            commands::unlock_vault,
            commands::lock_vault,
            commands::list_tokens_with_codes,
            commands::save_token,
            commands::delete_token,
            commands::list_deleted_tokens,
            commands::restore_token,
            commands::purge_token,
            commands::toggle_pin,
            commands::increment_hotp,
            commands::import_uris_text,
            commands::import_qr_image,
            commands::import_vault_json,
            commands::export_plain_uris,
            commands::export_vault_json,
            commands::export_single_token_json,
            commands::export_google_migration,
            commands::get_token_qr_svg,
            commands::set_vault_encryption,
            commands::update_settings,
            commands::apply_appearance,
            commands::set_wallpaper,
            commands::clear_wallpaper,
            commands::get_wallpaper,
            commands::set_quick_hotkey,
            commands::hide_quick_window,
            commands::open_main_window,
            commands::test_sync_server,
            commands::check_remote_update,
            commands::sync_now,
            commands::list_change_logs,
            commands::clear_change_logs,
            commands::get_autostart,
            commands::set_autostart,
            commands::check_for_updates,
            commands::download_and_install_update,
            commands::open_external_url,
            commands::win_minimize,
            commands::win_toggle_maximize,
            commands::win_close,
            commands::win_start_drag,
        ])
        .run(tauri::generate_context!())
        .expect("error while running TokiKey desktop");
}
