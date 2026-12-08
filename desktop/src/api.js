// Tauri v2 IPC bridge with a lightweight browser preview fallback

function getTauriInvoke() {
  return window.__TAURI__?.core?.invoke || null;
}

export async function invoke(cmd, args = {}) {
  const fn = getTauriInvoke();
  if (fn) return fn(cmd, args);
  return previewMock(cmd, args);
}

const mockState = {
  encrypted_on_disk: false,
  unlocked: true,
  wallpaper: null,
  settings: {
    theme: "twilight",
    clipboard_clear_sec: 30,
    show_next_code: true,
    appearance: {
      backdrop: "mica_alt",
      color_mode: "dark",
      accent: "#4A9EFF",
      glass_intensity: 0.65,
      surface_opacity: 0.78,
      wallpaper_clarity: 0.85,
      wallpaper_opacity: 0.35,
      has_wallpaper: false,
      columns: 2,
      display_mode: "avatar_name_code",
    },
    sync: {
      enabled: false,
      server_url: "",
      space_id: "personal",
      sync_token: "",
      mode: "e2ee",
      last_server_rev: 0,
      last_sync_ms: 0,
      sync_salt_b64: "",
    },
  },
  items: [
    {
      id: "demo-1", issuer: "GitHub", account: "toki@example.com",
      secret: "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", token_type: "totp",
      algorithm: "SHA1", digits: 6, period: 30, counter: 0,
      group: "开发", icon: "", color: "", pinned: true, note: "",
      created_at_ms: Date.now(), updated_at_ms: Date.now(), deleted: false,
    },
    {
      id: "demo-2", issuer: "Steam", account: "player",
      secret: "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", token_type: "steam",
      algorithm: "SHA1", digits: 5, period: 30, counter: 0,
      group: "游戏", icon: "", color: "", pinned: false, note: "",
      created_at_ms: Date.now(), updated_at_ms: Date.now(), deleted: false,
    },
  ],
};

async function previewMock(cmd, args) {
  const sec = Math.floor(Date.now() / 1000);
  if (cmd === "get_bootstrap") {
    return {
      data_dir: "Preview",
      encrypted_on_disk: mockState.encrypted_on_disk,
      unlocked: mockState.unlocked,
      settings: mockState.settings,
    };
  }
  if (cmd === "get_wallpaper") return mockState.wallpaper;
  if (cmd === "set_wallpaper") { mockState.wallpaper = args.dataUrl; mockState.settings.appearance.has_wallpaper = true; return true; }
  if (cmd === "clear_wallpaper") { mockState.wallpaper = null; mockState.settings.appearance.has_wallpaper = false; return true; }
  if (cmd === "apply_appearance") { mockState.settings.appearance = args.appearance; return args.appearance; }
  if (cmd === "list_tokens_with_codes") {
    return mockState.items.filter((i) => !i.deleted).map((item) => ({
      item,
      snapshot: {
        id: item.id,
        code: item.token_type === "steam" ? "PV9M4" : "287082",
        next_code: item.token_type === "steam" ? "VHHQY" : "514920",
        remaining_sec: 30 - (sec % 30),
        period: 30,
      },
    }));
  }
  if (cmd === "update_settings") { mockState.settings = args.settings; return args.settings; }
  if (cmd === "toggle_pin") {
    const it = mockState.items.find((x) => x.id === args.id);
    if (it) it.pinned = !it.pinned;
    return it?.pinned ?? false;
  }
  if (cmd === "delete_token") {
    const it = mockState.items.find((x) => x.id === args.id);
    if (it) it.deleted = true;
    return true;
  }
  if (cmd.startsWith("win_")) return null;
  throw new Error(`命令 ${cmd} 需要在桌面端运行`);
}
