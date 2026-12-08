import { invoke } from "./api.js";
import { BLINK_ACCENTS } from "./icons.js";

const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));

function hexToRgb(hex) {
  const clean = (hex || "#4A9EFF").replace("#", "");
  const n = parseInt(clean.length === 3 ? clean.split("").map((c) => c + c).join("") : clean, 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

export function resolveIsDark(colorMode) {
  if (colorMode === "dark") return true;
  if (colorMode === "light") return false;
  return window.matchMedia?.("(prefers-color-scheme: dark)")?.matches ?? true;
}

// Faithful port of Blink v2 Theme.cpp ResolvePalette()
export function applyAppearanceCSS(cfg, wallpaperDataUrl) {
  const dark = resolveIsDark(cfg.color_mode);
  const op = clamp(cfg.surface_opacity ?? 0.78, 0.10, 1.0);
  const glass = clamp(cfg.glass_intensity ?? 0.65, 0.10, 1.0);
  const isSolid = cfg.backdrop === "solid";

  const tintA = isSolid
    ? clamp(op * 0.92, 0.08, 0.98)
    : clamp(glass * 0.56 * op, 0.04, 0.86);

  const root = document.documentElement;
  root.setAttribute("data-color", dark ? "dark" : "light");

  const [ar, ag, ab] = hexToRgb(cfg.accent || "#4A9EFF");
  root.style.setProperty("--accent", cfg.accent || "#4A9EFF");
  root.style.setProperty("--accent-subtle", `rgba(${ar}, ${ag}, ${ab}, ${dark ? 0.26 : 0.18})`);

  if (dark) {
    const luma = Math.round((isSolid ? 0.08 : 0.08 + 0.10 * glass) * 255);
    const sideA = isSolid ? clamp(op * 0.50, 0.06, 0.96) : clamp((0.12 + 0.42 * glass) * op, 0.05, 0.94);
    const cardA = isSolid ? clamp(op * 0.58, 0.08, 0.98) : clamp((0.18 + 0.46 * glass) * op, 0.08, 0.95);
    const hovA = clamp(op * 0.68 + 0.14, 0.18, 0.92);
    const bdrA = isSolid ? 0.16 + 0.06 * op : 0.10 + 0.08 * glass;
    root.style.setProperty("--window-tint", `rgba(${luma}, ${luma + 3}, ${luma + 8}, ${tintA.toFixed(3)})`);
    root.style.setProperty("--sidebar-bg", `rgba(28, 31, 38, ${sideA.toFixed(3)})`);
    root.style.setProperty("--card-bg", `rgba(36, 39, 49, ${cardA.toFixed(3)})`);
    root.style.setProperty("--card-hover", `rgba(61, 69, 87, ${hovA.toFixed(3)})`);
    root.style.setProperty("--border", `rgba(255, 255, 255, ${bdrA.toFixed(3)})`);
  } else {
    const luma = Math.round((isSolid ? 0.97 : 0.94 + 0.05 * glass) * 255);
    const sideA = isSolid ? clamp(op * 0.54, 0.08, 0.96) : clamp((0.16 + 0.44 * glass) * op, 0.06, 0.95);
    const cardA = isSolid ? clamp(op * 0.64, 0.10, 0.98) : clamp((0.22 + 0.48 * glass) * op, 0.10, 0.96);
    const hovA = clamp(op * 0.72 + 0.12, 0.22, 0.92);
    const bdrA = isSolid ? 0.14 + 0.05 * op : 0.09 + 0.06 * glass;
    root.style.setProperty("--window-tint", `rgba(${luma}, ${luma + 2}, 255, ${tintA.toFixed(3)})`);
    root.style.setProperty("--sidebar-bg", `rgba(245, 247, 255, ${sideA.toFixed(3)})`);
    root.style.setProperty("--card-bg", `rgba(255, 255, 255, ${cardA.toFixed(3)})`);
    root.style.setProperty("--card-hover", `rgba(235, 240, 250, ${hovA.toFixed(3)})`);
    root.style.setProperty("--border", `rgba(0, 0, 0, ${bdrA.toFixed(3)})`);
  }

  // Wallpaper layer (clarity decoupled from glass_intensity, exact Blink formula)
  const wpEl = document.getElementById("wallpaper-layer");
  if (wallpaperDataUrl) {
    const blurPx = (1 - clamp(cfg.wallpaper_clarity ?? 0.85, 0, 1)) * 18;
    wpEl.style.backgroundImage = `url("${wallpaperDataUrl}")`;
    wpEl.style.filter = blurPx > 0.1 ? `blur(${blurPx.toFixed(1)}px)` : "none";
    wpEl.style.opacity = String(clamp(cfg.wallpaper_opacity ?? 0.35, 0.05, 1.0));
  } else {
    wpEl.style.backgroundImage = "none";
    wpEl.style.opacity = "0";
  }
}

export function renderAppearanceDrawer(ctx) {
  const body = document.getElementById("drawer-body");
  const cfg = { ...ctx.appearance };
  body.innerHTML = "";

  const push = async (patch, rebuild = true) => {
    Object.assign(cfg, patch);
    await ctx.updateAppearance(cfg);
    if (rebuild) renderAppearanceDrawer(ctx);
  };

  const section = (title, children, valueText = "") => {
    const wrap = document.createElement("div");
    wrap.className = "drawer-section";
    const lbl = document.createElement("div");
    lbl.className = "drawer-label";
    lbl.innerHTML = `<span>${title}</span><span>${valueText}</span>`;
    wrap.appendChild(lbl);
    [].concat(children).forEach((c) => wrap.appendChild(c));
    return { wrap, lbl };
  };

  // 1. Backdrop Material
  const matGrid = document.createElement("div");
  matGrid.className = "chip-grid";
  [
    ["mica", "Mica"],
    ["mica_alt", "Mica Alt"],
    ["acrylic", "Acrylic 毛玻璃"],
    ["solid", "纯色"],
  ].forEach(([key, label]) => {
    const b = document.createElement("button");
    b.type = "button";
    b.className = `chip-btn ${cfg.backdrop === key ? "active" : ""}`;
    b.textContent = label;
    b.addEventListener("click", () => push({ backdrop: key }));
    matGrid.appendChild(b);
  });
  body.appendChild(section("窗口材质（Win11）", matGrid).wrap);

  // 1b. Lock glass backdrop when unfocused
  const lockWrap = document.createElement("label");
  lockWrap.className = "row-between";
  lockWrap.style.cursor = "pointer";
  const lockChk = document.createElement("input");
  lockChk.type = "checkbox";
  lockChk.checked = cfg.keep_glass_unfocused !== false;
  lockChk.addEventListener("change", () => push({ keep_glass_unfocused: lockChk.checked }));
  lockWrap.append(Object.assign(document.createElement("span"), { textContent: "脱离焦点时保持毛玻璃" }), lockChk);
  body.appendChild(lockWrap);

  // 2. Color Mode
  const modeGrid = document.createElement("div");
  modeGrid.className = "chip-grid three";
  [["system", "跟随系统"], ["dark", "深色"], ["light", "浅色"]].forEach(([key, label]) => {
    const b = document.createElement("button");
    b.type = "button";
    b.className = `chip-btn ${cfg.color_mode === key ? "active" : ""}`;
    b.textContent = label;
    b.addEventListener("click", () => push({ color_mode: key }));
    modeGrid.appendChild(b);
  });
  body.appendChild(section("深浅外观", modeGrid).wrap);

  // 3. Blink 5 Fluent Accent Swatches
  const swRow = document.createElement("div");
  swRow.className = "swatch-row";
  BLINK_ACCENTS.forEach((sw) => {
    const b = document.createElement("button");
    b.type = "button";
    b.className = `swatch ${(cfg.accent || "").toLowerCase() === sw.hex.toLowerCase() ? "active" : ""}`;
    b.style.background = sw.hex;
    b.title = sw.name;
    b.addEventListener("click", () => push({ accent: sw.hex }));
    swRow.appendChild(b);
  });
  body.appendChild(section("强调色", swRow).wrap);

  // 4. Sliders (Glass intensity & Surface opacity)
  const makeSlider = (title, key, min, max, step) => {
    const slider = document.createElement("input");
    slider.type = "range";
    slider.min = String(min);
    slider.max = String(max);
    slider.step = String(step);
    slider.value = String(cfg[key]);
    const { wrap, lbl } = section(title, slider, `${Math.round(cfg[key] * 100)}%`);
    slider.addEventListener("input", () => {
      cfg[key] = Number(slider.value);
      lbl.lastElementChild.textContent = `${Math.round(cfg[key] * 100)}%`;
      applyAppearanceCSS(cfg, ctx.wallpaper);
    });
    slider.addEventListener("change", () => push({ [key]: Number(slider.value) }, false));
    return wrap;
  };

  body.appendChild(makeSlider("毛玻璃强度", "glass_intensity", 0.10, 1.0, 0.02));
  body.appendChild(makeSlider("表面不透明度", "surface_opacity", 0.15, 1.0, 0.02));

  // 5. Custom Background Wallpaper
  const wpFile = document.createElement("input");
  wpFile.type = "file";
  wpFile.accept = "image/*";
  wpFile.hidden = true;
  wpFile.addEventListener("change", async () => {
    const f = wpFile.files?.[0];
    if (!f) return;
    const reader = new FileReader();
    reader.onload = async () => {
      const dataUrl = String(reader.result || "");
      try {
        await invoke("set_wallpaper", { dataUrl });
        await ctx.reloadWallpaper();
        renderAppearanceDrawer(ctx);
        ctx.toast("已应用自定义背景壁纸");
      } catch (err) {
        ctx.toast(String(err));
      }
    };
    reader.readAsDataURL(f);
  });

  const wpBtns = document.createElement("div");
  wpBtns.className = "chip-grid";
  const pickBtn = document.createElement("button");
  pickBtn.type = "button";
  pickBtn.className = "chip-btn";
  pickBtn.textContent = ctx.wallpaper ? "更换背景图…" : "选择背景图…";
  pickBtn.addEventListener("click", () => wpFile.click());
  const clrBtn = document.createElement("button");
  clrBtn.type = "button";
  clrBtn.className = "chip-btn";
  clrBtn.textContent = "清除壁纸";
  clrBtn.disabled = !ctx.wallpaper;
  clrBtn.addEventListener("click", async () => {
    await invoke("clear_wallpaper");
    await ctx.reloadWallpaper();
    renderAppearanceDrawer(ctx);
    ctx.toast("已清除背景壁纸");
  });
  wpBtns.append(pickBtn, clrBtn);
  body.appendChild(wpFile);
  body.appendChild(section("自定义背景壁纸", wpBtns).wrap);

  if (ctx.wallpaper) {
    body.appendChild(makeSlider("壁纸清晰度", "wallpaper_clarity", 0.0, 1.0, 0.02));
    body.appendChild(makeSlider("壁纸不透明度", "wallpaper_opacity", 0.05, 1.0, 0.02));
  }
}
