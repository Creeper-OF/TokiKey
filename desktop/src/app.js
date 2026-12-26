import { invoke } from "./api.js";
import { applyAppearanceCSS, renderAppearanceDrawer } from "./appearance.js";
import { formatCodeDisplay, ICONS, isImageDataUrl, resolveAvatarFallback } from "./icons.js";
import {
  downloadTextFile,
  fileToBase64,
  openHotkeyModal,
  openImportExportModal,
  openQrModal,
  openRemoteUpdatePrompt,
  openSecurityModal,
  openSyncModal,
  openTokenModal,
  openUpdateModal,
  parseSyncPairUri,
} from "./modals.js";

const isQuickMode = new URLSearchParams(window.location.search).get("mode") === "quick";

const state = {
  bootstrap: null,
  wallpaper: null,
  tokens: [],
  deletedTokens: [],
  filter: "all",
  search: "",
  copiedId: null,
  clipboardTimer: null,
  toastTimer: null,
  startupChecked: false,
};

const $ = (id) => document.getElementById(id);
const escapeHtml = (s) =>
  String(s).replace(/[&<>"']/g, (m) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[m]));

function showToast(msg) {
  const t = $("toast");
  t.textContent = msg;
  t.hidden = false;
  clearTimeout(state.toastTimer);
  state.toastTimer = setTimeout(() => { t.hidden = true; }, 2400);
}

function openModal(title, bodyNode) {
  hideContextMenu();
  $("modal-title").textContent = title;
  const host = $("modal-body");
  host.innerHTML = "";
  host.appendChild(bodyNode);
  $("modal-overlay").hidden = false;
}

function closeModal() {
  $("modal-overlay").hidden = true;
}

function openDrawer() {
  hideContextMenu();
  renderAppearanceDrawer(ctx);
  $("drawer-backdrop").hidden = false;
  $("appearance-drawer").hidden = false;
}

function closeDrawer() {
  $("drawer-backdrop").hidden = true;
  $("appearance-drawer").hidden = true;
}

function hideContextMenu() {
  $("ctx-menu").hidden = true;
}

function showContextMenu(x, y, tokenView) {
  const { item } = tokenView;
  const menu = $("ctx-menu");
  menu.innerHTML = "";

  const addItem = (iconHtml, label, onClick, danger = false) => {
    const btn = document.createElement("button");
    btn.type = "button";
    btn.className = `ctx-item${danger ? " danger" : ""}`;
    btn.innerHTML = `${iconHtml}<span>${escapeHtml(label)}</span>`;
    btn.addEventListener("click", async () => {
      hideContextMenu();
      await onClick();
    });
    menu.appendChild(btn);
  };
  const addSep = () => {
    const s = document.createElement("div");
    s.className = "ctx-sep";
    menu.appendChild(s);
  };

  addItem(ICONS.copy, "复制当前验证码", () => copyCode(tokenView));
  if (item.token_type === "hotp") {
    addItem(ICONS.refresh, `刷新下一码 (#${item.counter + 1})`, async () => {
      await invoke("increment_hotp", { id: item.id });
      await refreshTokens();
    });
  }
  addItem(ICONS.pin, item.pinned ? "取消星标置顶" : "星标置顶", async () => {
    await invoke("toggle_pin", { id: item.id });
    await refreshTokens();
    triggerAutoPush();
  });
  addSep();
  addItem(ICONS.edit, "修改令牌（昵称 / 头像 / 密钥）", () => openTokenModal(ctx, item));
  addItem(ICONS.save, "保存此令牌备份 (.json)", async () => {
    try {
      const json = await invoke("export_single_token_json", { id: item.id });
      const safeName = (item.issuer || item.account || "token").replace(/[\\/:*?"<>|]/g, "_");
      downloadTextFile(`tokikey-${safeName}.tokivault.json`, json);
      showToast("已保存该令牌的独立备份文件");
    } catch (err) {
      showToast(String(err));
    }
  });
  addItem(ICONS.qr, "查看二维码 / 复制链接", () => openQrModal(ctx, item));
  addSep();
  addItem(ICONS.trash, "移入最近删除", async () => {
    if (!confirm(`确定将「${item.issuer || item.account || "此令牌"}」移入最近删除吗？（可在左侧「最近删除」或 Web 端随时恢复）`)) return;
    await invoke("delete_token", { id: item.id });
    await refreshTokens();
    triggerAutoPush();
    showToast("已移入最近删除，可随时恢复");
  }, true);

  menu.hidden = false;
  const mw = menu.offsetWidth || 180;
  const mh = menu.offsetHeight || 220;
  const left = Math.min(x, window.innerWidth - mw - 8);
  const top = Math.min(y, window.innerHeight - mh - 8);
  menu.style.left = `${Math.max(8, left)}px`;
  menu.style.top = `${Math.max(8, top)}px`;
}

async function copyCode(tokenView) {
  const raw = tokenView.snapshot.code;
  try {
    await navigator.clipboard.writeText(raw);
  } catch {
    const ta = document.createElement("textarea");
    ta.value = raw;
    document.body.appendChild(ta);
    ta.select();
    document.execCommand("copy");
    ta.remove();
  }

  state.copiedId = tokenView.item.id;
  renderGrid();
  setTimeout(() => {
    if (state.copiedId === tokenView.item.id) {
      state.copiedId = null;
      renderGrid();
    }
  }, 850);

  if (isQuickMode) {
    setTimeout(() => invoke("hide_quick_window"), 280);
  }

  const clearSec = state.bootstrap?.settings?.clipboard_clear_sec || 0;
  clearTimeout(state.clipboardTimer);
  const formatted = formatCodeDisplay(raw, tokenView.item.token_type);
  if (clearSec > 0) {
    showToast(`已复制 ${formatted}（${clearSec}s 后自动清空）`);
    state.clipboardTimer = setTimeout(async () => {
      try {
        if ((await navigator.clipboard.readText()) === raw) await navigator.clipboard.writeText("");
      } catch {}
    }, clearSec * 1000);
  } else {
    showToast(`已复制 ${formatted}`);
  }
}

function getAppearance() {
  return state.bootstrap?.settings?.appearance || {
    backdrop: "mica_alt", color_mode: "system", accent: "#4A9EFF",
    glass_intensity: 0.65, surface_opacity: 0.78,
    wallpaper_clarity: 0.85, wallpaper_opacity: 0.35,
    has_wallpaper: false, columns: 2, display_mode: "avatar_name_code", keep_glass_unfocused: true,
  };
}

function syncChrome() {
  const b = state.bootstrap;
  if (!b) return;
  const ap = getAppearance();
  applyAppearanceCSS(ap, state.wallpaper);

  document.querySelectorAll(".seg-mini-btn").forEach((btn) => {
    btn.classList.toggle("active", Number(btn.dataset.cols) === (ap.columns || 2));
  });
  const grid = $("token-grid");
  grid.classList.remove("cols-1", "cols-2", "cols-3");
  grid.classList.add(isQuickMode ? "cols-1" : `cols-${ap.columns || 2}`);

  const isCompact = ap.display_mode === "avatar_code";
  $("btn-display-mode").textContent = isCompact ? "仅头像" : "含昵称";

  $("btn-lock").hidden = !b.encrypted_on_disk;
  $("btn-sync-quick").hidden = !b.settings.sync?.server_url;
  if ($("chk-side-autostart")) {
    $("chk-side-autostart").checked = Boolean(b.autostart_enabled);
  }
  $("vault-mode-line").textContent = `${b.encrypted_on_disk ? "主密码加密" : "免密模式"} · ${b.settings.sync?.server_url ? "自建同步" : "纯离线"}`;
  $("unlock-overlay").hidden = b.unlocked;
}

function renderSidebar() {
  $("count-all").textContent = String(state.tokens.length);
  $("count-pinned").textContent = String(state.tokens.filter((t) => t.item.pinned).length);
  const trashEl = $("count-trash");
  if (trashEl) trashEl.textContent = String(state.deletedTokens.length);

  const groups = new Map();
  for (const t of state.tokens) {
    const g = (t.item.group || "").trim();
    if (g) groups.set(g, (groups.get(g) || 0) + 1);
  }

  const host = $("group-list");
  host.innerHTML = "";
  for (const [name, cnt] of Array.from(groups.entries()).sort((a, b) => a[0].localeCompare(b[0]))) {
    const btn = document.createElement("button");
    btn.className = `nav-item ${state.filter === `group:${name}` ? "active" : ""}`;
    btn.innerHTML = `<span>${escapeHtml(name)}</span><span class="nav-count">${cnt}</span>`;
    btn.addEventListener("click", () => {
      state.filter = `group:${name}`;
      syncNavHighlight();
      renderGrid();
    });
    host.appendChild(btn);
  }
  syncNavHighlight();
}

function syncNavHighlight() {
  document.querySelectorAll(".sidebar .nav-item[data-filter]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.filter === state.filter);
  });
}

function renderGrid() {
  const grid = $("token-grid");
  grid.innerHTML = "";

  // Recently Deleted (Trash) recovery view
  if (state.filter === "trash" && !isQuickMode) {
    $("empty-state").hidden = state.deletedTokens.length > 0;
    for (const item of state.deletedTokens) {
      const fb = resolveAvatarFallback(item);
      const avatarHtml = isImageDataUrl(item.icon)
        ? `<span class="row-avatar"><img src="${item.icon}" alt="" draggable="false"/></span>`
        : `<span class="row-avatar" style="background:${escapeHtml(fb.bg)}">${escapeHtml(fb.glyph)}</span>`;
      const row = document.createElement("div");
      row.className = "token-row";
      row.innerHTML = `
        ${avatarHtml}
        <div class="row-center">
          <div class="row-name">${escapeHtml(item.issuer || item.account || "未命名")}</div>
          <div class="row-next">删除于 ${item.updated_at_ms ? new Date(item.updated_at_ms).toLocaleString() : "近期"}</div>
        </div>
        <button type="button" class="secondary-btn" data-act="restore">恢复</button>
        <button type="button" class="danger-btn" data-act="purge">彻底删</button>`;
      row.querySelector('[data-act="restore"]').addEventListener("click", async () => {
        await invoke("restore_token", { id: item.id });
        await refreshTokens();
        triggerAutoPush();
        showToast("已恢复该令牌");
      });
      row.querySelector('[data-act="purge"]').addEventListener("click", async () => {
        if (!confirm("彻底清除后本地无法再找回（仅云端历史快照可回滚），确认继续？")) return;
        await invoke("purge_token", { id: item.id });
        await refreshTokens();
      });
      grid.appendChild(row);
    }
    return;
  }

  const q = state.search.trim().toLowerCase();
  const list = state.tokens.filter(({ item }) => {
    if (state.filter === "pinned" && !item.pinned) return false;
    if (state.filter.startsWith("group:") && item.group !== state.filter.slice(6)) return false;
    if (!q) return true;
    return (
      item.issuer.toLowerCase().includes(q) ||
      item.account.toLowerCase().includes(q) ||
      item.group.toLowerCase().includes(q) ||
      item.note.toLowerCase().includes(q)
    );
  });

  $("empty-state").hidden = list.length > 0;

  const ap = getAppearance();
  const avatarOnly = ap.display_mode === "avatar_code";
  const showNext = state.bootstrap?.settings?.show_next_code !== false;
  const r = 12;
  const circ = 2 * Math.PI * r;

  for (const tv of list) {
    const { item, snapshot } = tv;
    const isTimed = item.token_type !== "hotp" && snapshot.period > 0;
    const expiring = isTimed && snapshot.remaining_sec <= 5;
    const dashOffset = isTimed ? circ * (1 - snapshot.remaining_sec / snapshot.period) : 0;

    const row = document.createElement("div");
    row.className = `token-row${avatarOnly ? " compact-mode" : ""}${expiring ? " expiring" : ""}${state.copiedId === item.id ? " copied" : ""}`;
    row.tabIndex = 0;
    row.title = `${item.issuer || item.account || "令牌"} · 左键复制 / 右键菜单`;

    row.addEventListener("click", (e) => {
      if (e.target.closest("button")) return;
      copyCode(tv);
    });
    row.addEventListener("contextmenu", (e) => {
      e.preventDefault();
      showContextMenu(e.clientX, e.clientY, tv);
    });
    row.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") { e.preventDefault(); copyCode(tv); }
    });

    const fb = resolveAvatarFallback(item);
    const avatarHtml = isImageDataUrl(item.icon)
      ? `<span class="row-avatar"><img src="${item.icon}" alt="" draggable="false"/></span>`
      : `<span class="row-avatar" style="background:${escapeHtml(fb.bg)}">${escapeHtml(fb.glyph)}</span>`;

    const displayName = item.issuer || item.account || "未命名";
    const nameHtml = avatarOnly
      ? ""
      : `<div class="row-name">${item.pinned ? '<span class="pin-dot" title="已置顶"></span>' : ""}<span>${escapeHtml(displayName)}</span></div>`;
    const nextHtml = showNext && expiring && snapshot.next_code
      ? `<div class="row-next">下一码 ${escapeHtml(formatCodeDisplay(snapshot.next_code, item.token_type))}</div>`
      : "";

    const rightHtml = isTimed
      ? `<div class="timer-ring" title="剩余 ${snapshot.remaining_sec} 秒">
           <svg viewBox="0 0 30 30">
             <circle class="ring-bg" cx="15" cy="15" r="${r}"></circle>
             <circle class="ring-fg" cx="15" cy="15" r="${r}" stroke-dasharray="${circ.toFixed(2)}" stroke-dashoffset="${dashOffset.toFixed(2)}"></circle>
           </svg>
           <span class="timer-sec">${snapshot.remaining_sec}</span>
         </div>`
      : `<button type="button" class="hotp-step" title="生成下一码">${ICONS.refresh}</button>`;

    row.innerHTML = `${avatarHtml}<div class="row-center">${nameHtml}<div class="row-code">${escapeHtml(formatCodeDisplay(snapshot.code, item.token_type))}</div>${nextHtml}</div>${rightHtml}`;

    const stepBtn = row.querySelector(".hotp-step");
    if (stepBtn) {
      stepBtn.addEventListener("click", async () => {
        await invoke("increment_hotp", { id: item.id });
        await refreshTokens();
      });
    }
    grid.appendChild(row);
  }
}

async function reloadWallpaper() {
  try {
    state.wallpaper = await invoke("get_wallpaper");
  } catch {
    state.wallpaper = null;
  }
  syncChrome();
}

async function updateAppearance(nextAp) {
  const saved = await invoke("apply_appearance", { appearance: nextAp });
  state.bootstrap.settings.appearance = saved;
  syncChrome();
  renderGrid();
}

let autoPushTimer = null;
let autoPushInFlight = false;

function triggerAutoPush() {
  const sync = state.bootstrap?.settings?.sync;
  if (!sync?.server_url || !state.bootstrap?.unlocked) return;
  clearTimeout(autoPushTimer);
  // 1.5s debounce + single-flight lock prevents multi-edit / multi-device broadcast storms
  autoPushTimer = setTimeout(async () => {
    if (autoPushInFlight) return;
    autoPushInFlight = true;
    try {
      const rep = await invoke("sync_now", { syncPassphrase: null });
      state.bootstrap = await invoke("get_bootstrap");
      if (!rep.skipped_noop && (rep.pulled > 0 || rep.deduped > 0)) {
        await refreshTokens();
      }
      syncChrome();
    } catch {
      // Offline or E2EE passphrase not cached: stay silent, user can sync manually
    } finally {
      autoPushInFlight = false;
    }
  }, 1500);
}

async function checkRemoteOnStartup() {
  if (isQuickMode || state.startupChecked || !state.bootstrap?.unlocked) return;
  const sync = state.bootstrap?.settings?.sync;
  if (!sync?.server_url) return;
  state.startupChecked = true;
  try {
    const st = await invoke("check_remote_update");
    if (!st.configured || !st.has_update) return;
    const rep = await invoke("sync_now", { syncPassphrase: null });
    await refreshAll();
    if (!rep.skipped_noop) {
      showToast(`已自动同步云端最新配置（版本 #${rep.latest_rev}）`);
    }
  } catch {
    // Network unreachable or E2EE passphrase not saved -> stay offline seamlessly
  }
}

async function refreshTokens() {
  if (!state.bootstrap?.unlocked) return;
  try {
    state.tokens = await invoke("list_tokens_with_codes");
    if (!isQuickMode) {
      state.deletedTokens = await invoke("list_deleted_tokens").catch(() => []);
    }
    renderSidebar();
    renderGrid();
  } catch (err) {
    showToast(String(err));
  }
}

async function refreshAll() {
  state.bootstrap = await invoke("get_bootstrap");
  await reloadWallpaper();
  if (state.bootstrap.unlocked) {
    await refreshTokens();
    checkRemoteOnStartup();
  }
}

const ctx = {
  get bootstrap() { return state.bootstrap; },
  get appearance() { return getAppearance(); },
  get wallpaper() { return state.wallpaper; },
  openModal,
  closeModal,
  toast: showToast,
  refresh: refreshAll,
  updateAppearance,
  reloadWallpaper,
  onMutation: triggerAutoPush,
};

async function init() {
  if (isQuickMode) {
    document.body.classList.add("quick-mode");
    const openMainBtn = document.createElement("button");
    openMainBtn.type = "button";
    openMainBtn.className = "tb-btn";
    openMainBtn.title = "展开主窗口";
    openMainBtn.textContent = "主窗";
    openMainBtn.addEventListener("click", () => invoke("open_main_window"));
    document.querySelector(".titlebar-tools").appendChild(openMainBtn);
  }

  $("ico-search").innerHTML = ICONS.search;
  $("btn-drawer").innerHTML = ICONS.palette;
  $("btn-sync-quick").innerHTML = ICONS.sync;
  $("btn-lock").innerHTML = ICONS.lock;
  $("cap-min").innerHTML = ICONS.min;
  $("cap-max").innerHTML = ICONS.max;
  $("cap-close").innerHTML = ICONS.close;

  // Frameless Win11 caption controls & drag fallback
  $("cap-min").addEventListener("click", () => invoke("win_minimize"));
  $("cap-max").addEventListener("click", () => invoke("win_toggle_maximize"));
  $("cap-close").addEventListener("click", () => invoke("win_close"));
  document.querySelector(".titlebar").addEventListener("mousedown", (e) => {
    if (e.target.closest("button, input, .seg-mini")) return;
    if (e.button === 0 && e.detail === 1) invoke("win_start_drag");
    if (e.button === 0 && e.detail === 2) invoke("win_toggle_maximize");
  });

  // Column & display mode toggles
  document.querySelectorAll(".seg-mini-btn").forEach((btn) => {
    btn.addEventListener("click", () => updateAppearance({ ...getAppearance(), columns: Number(btn.dataset.cols) }));
  });
  $("btn-display-mode").addEventListener("click", () => {
    const ap = getAppearance();
    const next = ap.display_mode === "avatar_code" ? "avatar_name_code" : "avatar_code";
    updateAppearance({ ...ap, display_mode: next });
  });

  $("btn-drawer").addEventListener("click", openDrawer);
  $("drawer-close").addEventListener("click", closeDrawer);
  $("drawer-backdrop").addEventListener("click", closeDrawer);
  $("modal-close").addEventListener("click", closeModal);
  $("modal-overlay").addEventListener("click", (e) => { if (e.target === $("modal-overlay")) closeModal(); });
  window.addEventListener("click", (e) => { if (!e.target.closest("#ctx-menu")) hideContextMenu(); });
  window.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      hideContextMenu();
      const hadOverlay = !$("modal-overlay").hidden || !$("appearance-drawer").hidden;
      closeModal();
      closeDrawer();
      if (isQuickMode && !hadOverlay) invoke("hide_quick_window");
    }
  });

  $("search-input").addEventListener("input", (e) => { state.search = e.target.value; renderGrid(); });
  $("btn-add").addEventListener("click", () => openTokenModal(ctx));
  $("btn-empty-add").addEventListener("click", () => openTokenModal(ctx));
  $("btn-open-io").addEventListener("click", () => openImportExportModal(ctx));
  $("btn-open-sync").addEventListener("click", () => openSyncModal(ctx));
  $("btn-sync-quick").addEventListener("click", () => openSyncModal(ctx));
  $("btn-open-security").addEventListener("click", () => openSecurityModal(ctx));
  $("btn-check-update")?.addEventListener("click", () => openUpdateModal(ctx));
  $("chk-side-autostart")?.addEventListener("change", async (e) => {
    const chk = e.target;
    try {
      const saved = await invoke("set_autostart", { enable: chk.checked });
      chk.checked = Boolean(saved);
      if (state.bootstrap) state.bootstrap.autostart_enabled = Boolean(saved);
      showToast(saved ? "已开启开机自启（启动后静默驻留托盘）" : "已关闭开机自启");
    } catch (err) {
      chk.checked = !chk.checked;
      showToast(String(err));
    }
  });
  $("btn-lock").addEventListener("click", async () => {
    try { await invoke("lock_vault"); state.tokens = []; await refreshAll(); showToast("保险库已锁定"); }
    catch (err) { showToast(String(err)); }
  });

  document.querySelectorAll(".sidebar .nav-item[data-filter]").forEach((btn) => {
    btn.addEventListener("click", () => { state.filter = btn.dataset.filter; syncNavHighlight(); renderGrid(); });
  });

  $("unlock-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const errEl = $("unlock-error");
    errEl.hidden = true;
    try {
      await invoke("unlock_vault", { passphrase: $("unlock-pass").value });
      $("unlock-pass").value = "";
      await refreshAll();
    } catch (err) {
      errEl.textContent = String(err);
      errEl.hidden = false;
    }
  });

  window.matchMedia?.("(prefers-color-scheme: dark)")?.addEventListener("change", () => {
    if (getAppearance().color_mode === "system") syncChrome();
  });

  // Global Ctrl+V QR image (or otpauth URI text) paste import
  window.addEventListener("paste", async (e) => {
    if (!state.bootstrap?.unlocked) return;
    const items = Array.from(e.clipboardData?.items || []);
    const imgItem = items.find((it) => it.type.startsWith("image/"));
    const imgFile = imgItem?.getAsFile() || Array.from(e.clipboardData?.files || []).find((f) => f.type.startsWith("image/"));
    if (imgFile) {
      e.preventDefault();
      try {
        const b64 = await fileToBase64(imgFile);
        const res = await invoke("import_qr_image", { imageB64: b64 });
        closeModal();
        if (res.pair_uri) {
          const pair = parseSyncPairUri(res.pair_uri);
          if (pair) { openSyncModal(ctx, pair); showToast("已识别服务端配对二维码"); return; }
        }
        await refreshTokens();
        if (res.added > 0) triggerAutoPush();
        if (res.added === 0 && res.errors?.length) {
          showToast(`二维码已识别，但非令牌格式：${res.errors[0]}`);
        } else {
          showToast(`识码成功：新增 ${res.added} 条，跳过 ${res.skipped} 条`);
        }
      } catch (err) {
        showToast(String(err));
      }
      return;
    }

    // If not typing inside an input/textarea, allow direct Ctrl+V of otpauth:// or tokikey-sync:// links
    if (e.target.closest("input, textarea")) return;
    const text = (e.clipboardData?.getData("text/plain") || "").trim();
    if (text.startsWith("tokikey-sync://")) {
      e.preventDefault();
      const pair = parseSyncPairUri(text);
      if (pair) { openSyncModal(ctx, pair); showToast("已自动填入同步配对链接"); }
      return;
    }
    if (text.startsWith("otpauth://") || text.startsWith("otpauth-migration://")) {
      e.preventDefault();
      try {
        const res = await invoke("import_uris_text", { text });
        await refreshTokens();
        if (res.added > 0) triggerAutoPush();
        showToast(`链接导入完成：新增 ${res.added} 条，跳过 ${res.skipped} 条`);
      } catch (err) {
        showToast(String(err));
      }
    }
  });

  const listen = window.__TAURI__?.event?.listen;
  if (listen) {
    listen("appearance-changed", async () => {
      await refreshAll();
    });
    listen("autostart-changed", (ev) => {
      const enabled = Boolean(ev.payload);
      if (state.bootstrap) state.bootstrap.autostart_enabled = enabled;
      if ($("chk-side-autostart")) $("chk-side-autostart").checked = enabled;
      const modalChk = document.getElementById("chk-modal-autostart");
      if (modalChk) modalChk.checked = enabled;
    });
    if (isQuickMode) {
      listen("quick-opened", async () => {
        state.search = "";
        $("search-input").value = "";
        await refreshAll();
        $("search-input").focus();
      });
    } else {
      listen("open-hotkey-settings", async () => {
        await refreshAll();
        openHotkeyModal(ctx);
      });
    }
  }

  await refreshAll();
  setInterval(refreshTokens, 1000);

  // Silent GitHub release check once on startup (main window only)
  if (!isQuickMode) {
    setTimeout(async () => {
      try {
        const res = await invoke("check_for_updates");
        if (res?.has_update) {
          const btn = $("btn-check-update");
          if (btn) btn.textContent = `检查更新 · 新版 v${res.latest_version}`;
          if ($("modal-overlay").hidden) {
            openUpdateModal(ctx, res);
          } else {
            showToast(`发现新版本 v${res.latest_version}，点击左侧「检查更新」查看`);
          }
        }
      } catch {
        // Offline / unreachable GitHub: fail silently on startup
      }
    }, 1500);
  }
}

init();
