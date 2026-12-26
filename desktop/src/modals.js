import { invoke } from "./api.js";
import { renderBrandSvg, resolveBrandIcon } from "./brand_icons.js";

function el(tag, attrs = {}, children = []) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === "className") node.className = v;
    else if (k === "textContent") node.textContent = v;
    else if (k === "innerHTML") node.innerHTML = v;
    else if (k.startsWith("on") && typeof v === "function") node.addEventListener(k.slice(2).toLowerCase(), v);
    else if (v !== false && v !== null && v !== undefined) node.setAttribute(k, v === true ? "" : String(v));
  }
  for (const child of [].concat(children)) {
    if (child == null) continue;
    node.appendChild(typeof child === "string" ? document.createTextNode(child) : child);
  }
  return node;
}

export function downloadTextFile(filename, content, mime = "application/json;charset=utf-8") {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export function fileToBase64(file) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(new Error("读取图片失败"));
    reader.readAsDataURL(file);
  });
}

function resizeAvatarFile(file, size = 128) {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onerror = () => reject(new Error("读取头像失败"));
    reader.onload = () => {
      const img = new Image();
      img.onerror = () => reject(new Error("不支持的图片格式"));
      img.onload = () => {
        const canvas = document.createElement("canvas");
        canvas.width = size;
        canvas.height = size;
        const c = canvas.getContext("2d");
        const side = Math.min(img.width, img.height);
        const sx = (img.width - side) / 2;
        const sy = (img.height - side) / 2;
        c.drawImage(img, sx, sy, side, side, 0, 0, size, size);
        resolve(canvas.toDataURL("image/webp", 0.86));
      };
      img.src = String(reader.result || "");
    };
    reader.readAsDataURL(file);
  });
}

export function openTokenModal(ctx, editItem = null) {
  const isEdit = Boolean(editItem);
  let activeTab = isEdit ? "manual" : "qr";

  const body = el("div", { className: "form-stack" });
  const tabHost = el("div", { className: "form-stack" });

  function renderTabs() {
    tabHost.innerHTML = "";
    if (!isEdit) {
      const seg = el("div", { className: "segmented" }, [
        el("button", { type: "button", className: `seg-btn ${activeTab === "qr" ? "active" : ""}`, textContent: "二维码图片", onClick: () => { activeTab = "qr"; renderTabs(); } }),
        el("button", { type: "button", className: `seg-btn ${activeTab === "uri" ? "active" : ""}`, textContent: "粘贴链接", onClick: () => { activeTab = "uri"; renderTabs(); } }),
        el("button", { type: "button", className: `seg-btn ${activeTab === "manual" ? "active" : ""}`, textContent: "手动输入", onClick: () => { activeTab = "manual"; renderTabs(); } }),
      ]);
      tabHost.appendChild(seg);
    }

    if (activeTab === "qr") {
      const fileInput = el("input", { type: "file", accept: "image/*", hidden: true });
      const zone = el("div", { className: "dropzone", onClick: () => fileInput.click() }, [
        el("strong", { textContent: "点击选择 / 拖入二维码图片，或直接按 Ctrl+V 粘贴截图" }),
        el("span", { className: "muted", textContent: "自动识别 otpauth:// 令牌、Google 迁移码，以及自建服务端配对二维码（tokikey-sync://）" }),
      ]);
      const handleImg = async (file) => {
        try {
          const b64 = await fileToBase64(file);
          const res = await invoke("import_qr_image", { imageB64: b64 });
          ctx.closeModal();
          if (res.pair_uri) {
            const pair = parseSyncPairUri(res.pair_uri);
            if (pair) { openSyncModal(ctx, pair); ctx.toast("已识别服务端配对二维码"); return; }
          }
          await ctx.refresh();
          if (res.added > 0) ctx.onMutation?.();
          if (res.added === 0 && res.errors?.length) {
            ctx.toast(`二维码已识别，但非令牌格式：${res.errors[0]}`);
          } else {
            ctx.toast(`导入完成：新增 ${res.added} 条，跳过重复 ${res.skipped} 条`);
          }
        } catch (err) {
          ctx.toast(String(err));
        }
      };
      fileInput.addEventListener("change", () => { if (fileInput.files?.[0]) handleImg(fileInput.files[0]); });
      zone.addEventListener("dragover", (e) => e.preventDefault());
      zone.addEventListener("drop", (e) => {
        e.preventDefault();
        const f = e.dataTransfer?.files?.[0];
        if (f) handleImg(f);
      });
      tabHost.appendChild(fileInput);
      tabHost.appendChild(zone);
      return;
    }

    if (activeTab === "uri") {
      const area = el("textarea", { rows: 6, placeholder: "粘贴一条或多条链接（每行一条）：\notpauth://totp/GitHub:alice?secret=...\notpauth-migration://offline?data=...\ntokikey-sync://pair?server=https://auth.example.com&..." });
      const submitBtn = el("button", {
        type: "button",
        className: "primary-btn",
        textContent: "解析并导入",
        onClick: async () => {
          try {
            const raw = area.value.trim();
            if (raw.startsWith("tokikey-sync://")) {
              const pair = parseSyncPairUri(raw);
              if (pair) {
                ctx.closeModal();
                openSyncModal(ctx, pair);
                ctx.toast("已识别服务端配对链接");
                return;
              }
            }
            const res = await invoke("import_uris_text", { text: area.value });
            ctx.closeModal();
            await ctx.refresh();
            if (res.added > 0) ctx.onMutation?.();
            const errNote = res.errors.length ? `（${res.errors.length} 条失败）` : "";
            ctx.toast(`导入完成：新增 ${res.added} 条，跳过 ${res.skipped} 条${errNote}`);
          } catch (err) {
            ctx.toast(String(err));
          }
        },
      });
      tabHost.appendChild(area);
      tabHost.appendChild(el("div", { className: "row-actions" }, [submitBtn]));
      return;
    }

    // Manual / Edit form with custom avatar & nickname
    const item = editItem || {
      issuer: "", account: "", secret: "", token_type: "totp",
      algorithm: "SHA1", digits: 6, period: 30, counter: 0,
      group: "", icon: "", color: "", pinned: false, note: "",
    };
    let avatarData = item.icon || "";

    const avatarFile = el("input", { type: "file", accept: "image/*", hidden: true });
    const avatarPreview = el("div", { className: "avatar-preview", title: "点击上传自定义头像", onClick: () => avatarFile.click() });
    const avatarHint = el("span", { className: "muted", textContent: "" });
    const renderAvatarPreview = () => {
      avatarPreview.innerHTML = "";
      avatarPreview.style.background = "";
      if (avatarData && avatarData.startsWith("data:image/")) {
        avatarPreview.appendChild(el("img", { src: avatarData, alt: "头像" }));
        avatarHint.textContent = "当前使用自定义头像（点击「恢复自动」可切回品牌自动匹配，随备份/同步保存）";
        return;
      }
      const curIssuer = fIssuer ? fIssuer.value : item.issuer;
      const curAccount = fAccount ? fAccount.value : item.account;
      const curGroup = fGroup ? fGroup.value : item.group;
      const curType = fType ? fType.value : item.token_type;
      const brand = resolveBrandIcon(curIssuer, curAccount, curGroup, curType);
      if (brand) {
        avatarPreview.innerHTML = renderBrandSvg(brand);
        avatarHint.textContent = `已自动匹配「${brand.name}」图标 · 可随时上传自定义头像覆盖`;
      } else {
        avatarPreview.textContent = (curIssuer || curAccount || "头").slice(0, 2).toUpperCase();
        avatarHint.textContent = "未上传头像时将按服务名 / 账号自动匹配内置品牌图标";
      }
    };

    const fIssuer = el("input", { type: "text", value: item.issuer, placeholder: "自定义昵称 / 服务名（如 GitHub、Google）", onInput: renderAvatarPreview });
    const fAccount = el("input", { type: "text", value: item.account, placeholder: "账号（可选，如 alice@gmail.com）", onInput: renderAvatarPreview });
    const fSecret = el("input", { type: "text", value: item.secret, placeholder: "Base32 密钥（自动忽略空格与大小写）" });
    const fType = el("select", { onChange: renderAvatarPreview }, [
      el("option", { value: "totp", textContent: "TOTP（按时间刷新）", selected: item.token_type === "totp" }),
      el("option", { value: "hotp", textContent: "HOTP（按计数器刷新）", selected: item.token_type === "hotp" }),
      el("option", { value: "steam", textContent: "Steam Guard（5位字母码）", selected: item.token_type === "steam" }),
    ]);
    const fAlgo = el("select", {}, [
      el("option", { value: "SHA1", textContent: "SHA1", selected: item.algorithm === "SHA1" }),
      el("option", { value: "SHA256", textContent: "SHA256", selected: item.algorithm === "SHA256" }),
      el("option", { value: "SHA512", textContent: "SHA512", selected: item.algorithm === "SHA512" }),
    ]);
    const fDigits = el("input", { type: "number", value: item.digits || 6, min: 4, max: 10 });
    const fPeriod = el("input", { type: "number", value: item.period || 30, min: 5, max: 300 });
    const fCounter = el("input", { type: "number", value: item.counter || 0, min: 0 });
    const fGroup = el("input", { type: "text", value: item.group || "", placeholder: "分组（可选）", onInput: renderAvatarPreview });
    const fNote = el("input", { type: "text", value: item.note || "", placeholder: "备注（可选）" });

    avatarFile.addEventListener("change", async () => {
      const f = avatarFile.files?.[0];
      if (!f) return;
      try {
        avatarData = await resizeAvatarFile(f, 128);
        renderAvatarPreview();
      } catch (err) {
        ctx.toast(String(err));
      }
    });
    renderAvatarPreview();

    const avatarRow = el("div", { className: "avatar-picker" }, [
      avatarFile,
      avatarPreview,
      el("div", { className: "form-stack" }, [
        el("div", { className: "row-actions", style: "justify-content:flex-start" }, [
          el("button", { type: "button", className: "secondary-btn", textContent: "上传头像图片", onClick: () => avatarFile.click() }),
          el("button", { type: "button", className: "secondary-btn", textContent: "恢复自动", onClick: () => { avatarData = ""; renderAvatarPreview(); } }),
        ]),
        avatarHint,
      ]),
    ]);

    const form = el("form", {
      className: "form-stack",
      onSubmit: async (e) => {
        e.preventDefault();
        try {
          await invoke("save_token", {
            input: {
              id: editItem ? editItem.id : null,
              issuer: fIssuer.value,
              account: fAccount.value,
              secret: fSecret.value,
              token_type: fType.value,
              algorithm: fAlgo.value,
              digits: Number(fDigits.value) || 6,
              period: Number(fPeriod.value) || 30,
              counter: Number(fCounter.value) || 0,
              group: fGroup.value,
              icon: avatarData,
              color: item.color || "",
              pinned: Boolean(item.pinned),
              note: fNote.value,
            },
          });
          ctx.closeModal();
          await ctx.refresh();
          ctx.onMutation?.();
          ctx.toast(isEdit ? "已保存修改" : "已添加新令牌");
        } catch (err) {
          ctx.toast(String(err));
        }
      },
    }, [
      avatarRow,
      el("div", { className: "form-grid" }, [
        el("div", { className: "field" }, [el("label", { textContent: "昵称 / 服务名" }), fIssuer]),
        el("div", { className: "field" }, [el("label", { textContent: "账号（可选）" }), fAccount]),
      ]),
      el("div", { className: "field" }, [el("label", { textContent: "Base32 密钥 (Secret)" }), fSecret]),
      el("div", { className: "form-grid" }, [
        el("div", { className: "field" }, [el("label", { textContent: "令牌类型" }), fType]),
        el("div", { className: "field" }, [el("label", { textContent: "哈希算法" }), fAlgo]),
        el("div", { className: "field" }, [el("label", { textContent: "位数" }), fDigits]),
        el("div", { className: "field" }, [el("label", { textContent: "周期(秒) / HOTP计数" }), el("div", { className: "form-grid" }, [fPeriod, fCounter])]),
        el("div", { className: "field" }, [el("label", { textContent: "分组" }), fGroup]),
        el("div", { className: "field" }, [el("label", { textContent: "备注" }), fNote]),
      ]),
      el("div", { className: "row-actions" }, [
        el("button", { type: "button", className: "secondary-btn", textContent: "取消", onClick: ctx.closeModal }),
        el("button", { type: "submit", className: "primary-btn", textContent: isEdit ? "保存修改" : "添加令牌" }),
      ]),
    ]);
    tabHost.appendChild(form);
  }

  renderTabs();
  body.appendChild(tabHost);
  ctx.openModal(isEdit ? "编辑令牌" : "添加令牌 / 添加服务器", body);
}

export async function openQrModal(ctx, item) {
  try {
    const res = await invoke("get_token_qr_svg", { id: item.id });
    const body = el("div", { className: "qr-stage" }, [
      el("strong", { textContent: `${item.issuer || "未命名"} · ${item.account || ""}` }),
      el("div", { className: "qr-box", innerHTML: res.qr_svg }),
      el("p", { className: "muted", textContent: "使用任意支持 otpauth:// 的手机验证器扫描即可导入，绝无生态锁定。" }),
      el("div", { className: "row-actions" }, [
        el("button", {
          type: "button",
          className: "secondary-btn",
          textContent: "复制 otpauth:// 链接",
          onClick: async () => {
            await navigator.clipboard.writeText(res.uri);
            ctx.toast("已复制明文 otpauth:// 链接");
          },
        }),
      ]),
    ]);
    ctx.openModal("令牌二维码导出", body);
  } catch (err) {
    ctx.toast(String(err));
  }
}

export function openImportExportModal(ctx) {
  let tab = "export";
  const host = el("div", { className: "form-stack" });

  function render() {
    host.innerHTML = "";
    host.appendChild(el("div", { className: "segmented two" }, [
      el("button", { type: "button", className: `seg-btn ${tab === "export" ? "active" : ""}`, textContent: "自由导出（明文 / 加密）", onClick: () => { tab = "export"; render(); } }),
      el("button", { type: "button", className: `seg-btn ${tab === "import" ? "active" : ""}`, textContent: "导入备份文件", onClick: () => { tab = "import"; render(); } }),
    ]));

    if (tab === "export") {
      const encPass = el("input", { type: "password", placeholder: "仅加密导出需要填写密码…" });
      const qrResult = el("div", { className: "form-stack" });

      host.appendChild(el("p", { className: "muted", textContent: "所有令牌归你完全所有，可随时无加密导出并迁移至其他任意验证器。" }));

      host.appendChild(el("div", { className: "row-between" }, [
        el("div", {}, [el("strong", { textContent: "明文 otpauth:// URI 列表" }), el("p", { className: "muted", textContent: "纯文本每行一条，通用性最高" })]),
        el("button", {
          type: "button", className: "secondary-btn", textContent: "下载 .txt",
          onClick: async () => {
            const txt = await invoke("export_plain_uris");
            downloadTextFile("tokikey-plain-uris.txt", txt, "text/plain;charset=utf-8");
            ctx.toast("已导出明文 otpauth:// 列表");
          },
        }),
      ]));

      host.appendChild(el("div", { className: "row-between" }, [
        el("div", {}, [el("strong", { textContent: "明文通用 JSON 备份" }), el("p", { className: "muted", textContent: "不加密，保留分组、置顶与备注" })]),
        el("button", {
          type: "button", className: "secondary-btn", textContent: "下载明文 JSON",
          onClick: async () => {
            const json = await invoke("export_vault_json", { encrypt: false, passphrase: null });
            downloadTextFile("tokikey-plain-backup.tokivault.json", json);
            ctx.toast("已导出明文 JSON 备份");
          },
        }),
      ]));

      host.appendChild(el("div", { className: "section-sep" }));
      host.appendChild(el("div", { className: "field" }, [
        el("label", { textContent: "可选：密码加密备份（Argon2id + AES-256-GCM）" }),
        encPass,
      ]));
      host.appendChild(el("div", { className: "row-actions" }, [
        el("button", {
          type: "button", className: "secondary-btn", textContent: "生成 Google 迁移二维码",
          onClick: async () => {
            try {
              const batches = await invoke("export_google_migration");
              qrResult.innerHTML = "";
              if (!batches.length) {
                ctx.toast("当前没有可导出为 Google 迁移码的 TOTP/HOTP 令牌");
                return;
              }
              batches.forEach((b, idx) => {
                qrResult.appendChild(el("div", { className: "qr-stage" }, [
                  el("strong", { textContent: `迁移二维码 第 ${idx + 1} / ${batches.length} 批` }),
                  el("div", { className: "qr-box", innerHTML: b.qr_svg }),
                ]));
              });
            } catch (err) { ctx.toast(String(err)); }
          },
        }),
        el("button", {
          type: "button", className: "primary-btn", textContent: "下载加密 .tokivault",
          onClick: async () => {
            try {
              const json = await invoke("export_vault_json", { encrypt: true, passphrase: encPass.value });
              downloadTextFile("tokikey-encrypted-backup.tokivault", json);
              ctx.toast("已导出加密 .tokivault 备份");
            } catch (err) { ctx.toast(String(err)); }
          },
        }),
      ]));
      host.appendChild(qrResult);
      return;
    }

    // Import vault JSON
    const fileInput = el("input", { type: "file", accept: ".tokivault,.json,.txt" });
    const passInput = el("input", { type: "password", placeholder: "若为加密 .tokivault 则填密码，明文留空即可" });
    const btn = el("button", {
      type: "button",
      className: "primary-btn",
      textContent: "开始导入合并",
      onClick: async () => {
        const file = fileInput.files?.[0];
        if (!file) return ctx.toast("请先选择备份文件");
        try {
          const text = await file.text();
          let res;
          if (text.trim().startsWith("{")) {
            res = await invoke("import_vault_json", { jsonText: text, passphrase: passInput.value || null });
          } else {
            res = await invoke("import_uris_text", { text });
          }
          ctx.closeModal();
          await ctx.refresh();
          ctx.toast(`导入合并完成：新增 ${res.added} 条，跳过/更新 ${res.skipped} 条`);
        } catch (err) {
          ctx.toast(String(err));
        }
      },
    });
    host.appendChild(el("div", { className: "field" }, [el("label", { textContent: "选择 .tokivault / JSON / otpauth 文本文件" }), fileInput]));
    host.appendChild(el("div", { className: "field" }, [el("label", { textContent: "备份密码（明文文件留空）" }), passInput]));
    host.appendChild(el("div", { className: "row-actions" }, [btn]));
  }

  render();
  ctx.openModal("导入与自由导出", host);
}

export function parseSyncPairUri(raw) {
  try {
    const u = new URL(raw.trim());
    if (u.protocol !== "tokikey-sync:") return null;
    const p = u.searchParams;
    return {
      server_url: p.get("server") || "",
      space_id: p.get("space") || "personal",
      auth_mode: p.get("auth") === "account" ? "account" : "token",
      sync_token: p.get("token") || "",
      auth_username: p.get("user") || "",
    };
  } catch {
    return null;
  }
}

export function openRemoteUpdatePrompt(ctx, remoteRev, localRev) {
  const fNeverAsk = el("input", { type: "checkbox", checked: false });
  const body = el("div", { className: "form-stack" }, [
    el("p", {
      className: "muted",
      textContent: `检测到云端自建服务端已有最新令牌配置（云端版本 #${remoteRev}，本地 #${localRev}）。是否立即拉取并更新到本地？`,
    }),
    el("label", { className: "row-between", style: "cursor:pointer" }, [
      el("span", { textContent: "以后自动更新最新配置，不再提示" }),
      fNeverAsk,
    ]),
    el("div", { className: "row-actions" }, [
      el("button", { type: "button", className: "secondary-btn", textContent: "暂不更新", onClick: ctx.closeModal }),
      el("button", {
        type: "button",
        className: "primary-btn",
        textContent: "确认更新",
        onClick: async () => {
          try {
            if (fNeverAsk.checked) {
              const cur = ctx.bootstrap.settings;
              await invoke("update_settings", {
                settings: { ...cur, sync: { ...cur.sync, auto_sync_silent: true } },
              });
            }
            const rep = await invoke("sync_now", { syncPassphrase: null });
            ctx.closeModal();
            await ctx.refresh();
            ctx.toast(`已更新到云端最新版本 #${rep.latest_rev}`);
          } catch (err) {
            ctx.toast(String(err));
          }
        },
      }),
    ]),
  ]);
  ctx.openModal("发现云端新版本配置", body);
}

export function openSyncModal(ctx, pairOverride = null) {
  const s = ctx.bootstrap.settings;
  const sync = { ...(s.sync || {}), ...(pairOverride || {}) };

  const fPair = el("input", { type: "text", placeholder: "粘贴 Web 控制台复制的 tokikey-sync://pair?... 一键填入" });
  const fUrl = el("input", { type: "url", value: sync.server_url || "", placeholder: "例如 http://192.168.1.10:18720 或 https://sync.yourdomain.com" });
  const fSpace = el("input", { type: "text", value: sync.space_id || "personal", placeholder: "同步空间 ID" });
  const fAuthMode = el("select", {}, [
    el("option", { value: "token", textContent: "访问密钥（Bearer Token）", selected: sync.auth_mode !== "account" }),
    el("option", { value: "account", textContent: "账号密码（超管或空间独立账号）", selected: sync.auth_mode === "account" }),
  ]);
  const fToken = el("input", { type: "password", value: sync.sync_token || "", placeholder: "空间独立 Sync Token" });
  const fUser = el("input", { type: "text", value: sync.auth_username || "", placeholder: "同步账号" });
  const fUserPass = el("input", { type: "password", value: sync.auth_password || "", placeholder: "同步账号密码" });
  const fMode = el("select", {}, [
    el("option", { value: "plain", textContent: "不加密（明文保存，免填同步口令）", selected: sync.mode === "plain" }),
    el("option", { value: "e2ee", textContent: "端到端加密（Argon2id + AES-256-GCM，服务端零知识）", selected: sync.mode !== "plain" }),
  ]);
  const fPass = el("input", { type: "password", value: sync.sync_passphrase || "", placeholder: "端到端同步加密口令（永不上传服务器）" });
  const passBox = el("div", { className: "field" }, [el("label", { textContent: "端到端同步加密口令（仅开启加密时需要）" }), fPass]);
  const syncModeVisibility = () => {
    passBox.hidden = fMode.value === "plain";
  };
  fMode.addEventListener("change", syncModeVisibility);
  syncModeVisibility();

  const tokenBox = el("div", { className: "field" }, [el("label", { textContent: "访问密钥 (Bearer Token)" }), fToken]);
  const accountBox = el("div", { className: "form-grid" }, [
    el("div", { className: "field" }, [el("label", { textContent: "同步账号" }), fUser]),
    el("div", { className: "field" }, [el("label", { textContent: "账号密码" }), fUserPass]),
  ]);
  const syncAuthVisibility = () => {
    const isAcc = fAuthMode.value === "account";
    tokenBox.hidden = isAcc;
    accountBox.hidden = !isAcc;
  };
  fAuthMode.addEventListener("change", syncAuthVisibility);
  syncAuthVisibility();

  fPair.addEventListener("input", () => {
    const parsed = parseSyncPairUri(fPair.value);
    if (!parsed) return;
    if (parsed.server_url) fUrl.value = parsed.server_url;
    if (parsed.space_id) fSpace.value = parsed.space_id;
    fAuthMode.value = parsed.auth_mode;
    if (parsed.sync_token) fToken.value = parsed.sync_token;
    if (parsed.auth_username) fUser.value = parsed.auth_username;
    syncAuthVisibility();
    ctx.toast("已自动识别并填入配对配置");
  });

  const statusLine = el("p", {
    className: "muted",
    textContent: sync.last_sync_ms
      ? `上次同步：${new Date(sync.last_sync_ms).toLocaleString()}（服务端版本 #${sync.last_server_rev || 0}）`
      : "清空服务端地址即保持纯离线零联网。",
  });

  const saveCfg = async () => {
    const newUrl = fUrl.value.trim();
    const newSpace = fSpace.value.trim() || "personal";
    const endpointChanged = newUrl !== (sync.server_url || "") || newSpace !== (sync.space_id || "personal");
    const nextSettings = {
      ...s,
      sync: {
        ...sync,
        enabled: Boolean(newUrl),
        server_url: newUrl,
        space_id: newSpace,
        auth_mode: fAuthMode.value,
        sync_token: fToken.value.trim(),
        auth_username: fUser.value.trim(),
        auth_password: fUserPass.value,
        mode: fMode.value,
        sync_passphrase: fPass.value,
        auto_sync_silent: true,
        last_server_rev: endpointChanged ? 0 : (sync.last_server_rev || 0),
        synced_fingerprints: endpointChanged ? {} : (sync.synced_fingerprints || {}),
      },
    };
    await invoke("update_settings", { settings: nextSettings });
    await ctx.refresh();
  };

  const body = el("div", { className: "form-stack" }, [
    el("div", { className: "field" }, [el("label", { textContent: "一键配对链接（也可直接 Ctrl+V 粘贴配对二维码截图）" }), fPair]),
    el("div", { className: "form-grid" }, [
      el("div", { className: "field" }, [el("label", { textContent: "自建服务端地址" }), fUrl]),
      el("div", { className: "field" }, [el("label", { textContent: "同步空间 ID" }), fSpace]),
    ]),
    el("div", { className: "field" }, [el("label", { textContent: "服务端鉴权方式（访问密钥或账号密码自选）" }), fAuthMode]),
    tokenBox,
    accountBox,
    el("div", { className: "field" }, [el("label", { textContent: "同步数据是否加密（由你自主选择）" }), fMode]),
    passBox,
    el("p", {
      className: "muted",
      textContent: "启动与增删改时自动静默增量同步；所有操作记录均可在「变更记录」查看，误删可在「最近删除」或服务端历史快照一键恢复。",
    }),
    statusLine,
    el("div", { className: "row-actions" }, [
      sync.server_url
        ? el("button", {
            type: "button",
            className: "danger-btn",
            textContent: "清除同步配置",
            onClick: async () => {
              if (!confirm("确定清除本机保存的同步服务端配置并切回纯离线模式吗？（不会删除本地令牌）")) return;
              try {
                await invoke("update_settings", {
                  settings: {
                    ...s,
                    sync: {
                      enabled: false,
                      server_url: "",
                      space_id: "personal",
                      auth_mode: "token",
                      sync_token: "",
                      auth_username: "",
                      auth_password: "",
                      mode: "e2ee",
                      sync_passphrase: "",
                      auto_sync_silent: false,
                      last_server_rev: 0,
                      last_sync_ms: 0,
                      sync_salt_b64: "",
                      device_name: sync.device_name || "",
                      synced_fingerprints: {},
                    },
                  },
                });
                ctx.closeModal();
                await ctx.refresh();
                ctx.toast("已清除同步配置，当前为纯离线模式");
              } catch (err) { ctx.toast(String(err)); }
            },
          })
        : null,
      el("button", {
        type: "button", className: "secondary-btn", textContent: "变更记录",
        onClick: () => openChangeLogsModal(ctx),
      }),
      el("button", {
        type: "button", className: "secondary-btn", textContent: "测试连接与时钟",
        onClick: async () => {
          try {
            const skew = await invoke("test_sync_server", { serverUrl: fUrl.value });
            const sec = (skew / 1000).toFixed(2);
            statusLine.textContent = `连接成功！时间差：${sec} 秒${Math.abs(skew) > 5000 ? "（建议校准系统时间）" : "（正常）"}`;
          } catch (err) { statusLine.textContent = String(err); }
        },
      }),
      el("button", {
        type: "button", className: "secondary-btn", textContent: "仅保存",
        onClick: async () => {
          try { await saveCfg(); ctx.toast("已保存同步配置"); }
          catch (err) { ctx.toast(String(err)); }
        },
      }),
      el("button", {
        type: "button", className: "primary-btn", textContent: "保存并立即同步",
        onClick: async () => {
          try {
            await saveCfg();
            const rep = await invoke("sync_now", { syncPassphrase: fPass.value || null });
            await ctx.refresh();
            if (rep.skipped_noop) {
              statusLine.textContent = `已是最新（版本 #${rep.latest_rev}），内容一致已跳过上下行`;
              ctx.toast("内容一致，无需同步");
            } else {
              statusLine.textContent = `${rep.summary}（版本 #${rep.latest_rev}）`;
              ctx.toast(`同步成功（版本 #${rep.latest_rev}）`);
            }
          } catch (err) {
            statusLine.textContent = String(err);
            ctx.toast(String(err));
          }
        },
      }),
    ]),
  ]);

  ctx.openModal("自建同步服务端设置", body);
}

async function openChangeLogsModal(ctx) {
  const logs = await invoke("list_change_logs").catch(() => []);
  const actMap = {
    add: "新增", edit: "修改", delete: "删除", restore: "恢复",
    dedup: "去重", sync_push: "同步上行", sync_pull: "同步下行",
  };
  const list = logs.length
    ? logs.map((l) => el("div", {
        style: "padding:8px 10px;border-radius:8px;background:rgba(128,128,128,0.08);display:flex;flex-direction:column;gap:2px",
      }, [
        el("div", { style: "font-size:12.5px;font-weight:600" }, [
          `[${actMap[l.action] || l.action}] ${l.detail}`,
        ]),
        el("div", { style: "font-size:11.5px;opacity:0.7" }, [
          `${new Date(l.time_ms).toLocaleString()} · ${l.device || "本机"}`,
        ]),
      ]))
    : [el("p", { style: "opacity:0.7;font-size:13px", textContent: "暂无本地增删改或同步变更记录。" })];

  const body = el("div", { className: "form-stack" }, [
    el("div", { style: "max-height:360px;overflow-y:auto;display:flex;flex-direction:column;gap:8px" }, list),
    el("div", { className: "row-actions" }, [
      logs.length
        ? el("button", {
            type: "button", className: "danger-btn", textContent: "清空记录",
            onClick: async () => {
              await invoke("clear_change_logs");
              ctx.closeModal();
              ctx.toast("已清空变更记录");
            },
          })
        : null,
      el("button", { type: "button", className: "primary-btn", textContent: "返回同步设置", onClick: () => openSyncModal(ctx) }),
    ]),
  ]);
  ctx.openModal("本机增删改与同步变更记录（最近 100 条）", body);
}

export function openSecurityModal(ctx) {
  const b = ctx.bootstrap;
  const s = b.settings;

  const fClear = el("select", {}, [
    el("option", { value: "0", textContent: "不自动清理", selected: s.clipboard_clear_sec === 0 }),
    el("option", { value: "15", textContent: "15 秒后清空", selected: s.clipboard_clear_sec === 15 }),
    el("option", { value: "30", textContent: "30 秒后清空（推荐）", selected: s.clipboard_clear_sec === 30 }),
    el("option", { value: "60", textContent: "60 秒后清空", selected: s.clipboard_clear_sec === 60 }),
  ]);
  const fNext = el("input", { type: "checkbox", checked: s.show_next_code !== false });
  const fAutostart = el("input", {
    id: "chk-modal-autostart",
    type: "checkbox",
    className: "fluent-switch",
    checked: Boolean(b.autostart_enabled),
  });
  fAutostart.addEventListener("change", async () => {
    try {
      const saved = await invoke("set_autostart", { enable: fAutostart.checked });
      fAutostart.checked = Boolean(saved);
      ctx.bootstrap.autostart_enabled = Boolean(saved);
      const sideChk = document.getElementById("chk-side-autostart");
      if (sideChk) sideChk.checked = Boolean(saved);
      ctx.toast(saved ? "已开启 Windows 开机自启（启动后静默驻留托盘）" : "已关闭 Windows 开机自启");
    } catch (err) {
      fAutostart.checked = !fAutostart.checked;
      ctx.toast(String(err));
    }
  });
  const fPass = el("input", { type: "password", placeholder: "设置或更换主密码（至少 4 位）" });

  const body = el("div", { className: "form-stack" }, [
    el("div", { className: "field" }, [
      el("label", { textContent: "本地存储模式（完全由你决定是否加密）" }),
      el("p", {
        className: "muted",
        textContent: b.encrypted_on_disk
          ? "当前状态：已开启主密码加密（Argon2id + AES-256-GCM）。你可以随时更换密码或切回免密模式。"
          : "当前状态：本地免密极速模式（启动即用、无密码负担）。如需加密落盘，可在下方开启。",
      }),
      fPass,
      el("div", { className: "row-actions" }, [
        b.encrypted_on_disk
          ? el("button", {
              type: "button", className: "danger-btn", textContent: "关闭加密（切回免密模式）",
              onClick: async () => {
                if (!confirm("确定将本地存储切换为免密明文模式吗？")) return;
                try {
                  await invoke("set_vault_encryption", { enable: false, newPassphrase: null });
                  ctx.closeModal();
                  await ctx.refresh();
                  ctx.toast("已切换为本地免密模式");
                } catch (err) { ctx.toast(String(err)); }
              },
            })
          : null,
        el("button", {
          type: "button", className: "primary-btn",
          textContent: b.encrypted_on_disk ? "更新主密码" : "启用主密码加密",
          onClick: async () => {
            try {
              await invoke("set_vault_encryption", { enable: true, newPassphrase: fPass.value });
              ctx.closeModal();
              await ctx.refresh();
              ctx.toast("已启用本地 Argon2id + AES-256-GCM 加密保护");
            } catch (err) { ctx.toast(String(err)); }
          },
        }),
      ]),
    ]),
    el("div", { className: "section-sep" }),
    el("div", { className: "field" }, [el("label", { textContent: "点击复制后自动清空剪贴板" }), fClear]),
    el("label", { className: "row-between" }, [
      el("span", { textContent: "倒计时剩余 ≤ 5 秒时预览下一周期验证码" }),
      fNext,
    ]),
    el("label", { className: "row-between", style: "cursor:pointer" }, [
      el("span", { textContent: "开机自启（登录 Windows 时自动静默驻留系统托盘）" }),
      fAutostart,
    ]),
    el("div", { className: "row-between" }, [
      el("span", { textContent: `快捷列表全局热键：${s.quick_hotkey || "已禁用"}` }),
      el("button", { type: "button", className: "secondary-btn", textContent: "修改快捷键与托盘…", onClick: () => openHotkeyModal(ctx) }),
    ]),
    el("div", { className: "row-between" }, [
      el("span", { textContent: `当前版本：v${b.app_version || "1.5.0"}（启动时自动从 GitHub 检查更新）` }),
      el("button", { type: "button", className: "secondary-btn", textContent: "立即检查更新", onClick: () => openUpdateModal(ctx) }),
    ]),
    el("p", { className: "muted", textContent: `本地数据目录：${b.data_dir}（在程序同目录新建 portable.flag 可启用便携模式）` }),
    el("div", { className: "row-actions" }, [
      el("button", {
        type: "button", className: "primary-btn", textContent: "保存偏好",
        onClick: async () => {
          try {
            await invoke("update_settings", {
              settings: {
                ...s,
                clipboard_clear_sec: Number(fClear.value),
                show_next_code: fNext.checked,
              },
            });
            ctx.closeModal();
            await ctx.refresh();
            ctx.toast("已保存偏好设置");
          } catch (err) { ctx.toast(String(err)); }
        },
      }),
    ]),
  ]);

  ctx.openModal("安全与偏好设置", body);
}

export function openUpdateModal(ctx, initialRes = null) {
  const curVer = ctx.bootstrap?.app_version || "1.6.0";
  let curChannel = ctx.bootstrap?.settings?.update_channel || "direct";
  const CHANNELS = [
    { id: "direct", short: "直连 GitHub", desc: "直连 GitHub (Creeper-OF/TokiKey)" },
    { id: "mirror1", short: "镜像站 1", desc: "镜像站 1 (gh-proxy.com)" },
    { id: "mirror2", short: "镜像站 2", desc: "镜像站 2 (hk.gh-proxy.com)" },
  ];
  const box = el("div", { className: "form-stack" });

  function renderResult(res, errMsg = null, loading = false) {
    box.innerHTML = "";
    const chObj = CHANNELS.find((c) => c.id === curChannel) || CHANNELS[0];
    box.appendChild(el("div", { className: "row-between" }, [
      el("span", { textContent: `当前版本：v${curVer}` }),
      el("span", { className: "muted", textContent: chObj.desc }),
    ]));

    const seg = el("div", { className: "segmented" }, CHANNELS.map((ch) =>
      el("button", {
        type: "button",
        className: `seg-btn ${curChannel === ch.id ? "active" : ""}`,
        textContent: ch.short,
        onClick: () => {
          curChannel = ch.id;
          if (ctx.bootstrap?.settings) ctx.bootstrap.settings.update_channel = ch.id;
          runCheck(ch.id);
        },
      })
    ));
    box.appendChild(seg);

    if (loading) {
      box.appendChild(el("p", { className: "muted", textContent: `正在通过「${chObj.desc}」获取最新发布版本…` }));
      return;
    }
    if (errMsg) {
      box.appendChild(el("div", { className: "error-text", textContent: `检查更新失败：${errMsg}` }));
      box.appendChild(el("p", { className: "muted", textContent: "若直连超时，可点击上方切换「镜像站 1」或「镜像站 2」重试。" }));
      box.appendChild(el("div", { className: "row-actions" }, [
        el("button", { type: "button", className: "secondary-btn", textContent: "重新检查", onClick: () => runCheck(curChannel) }),
        el("button", {
          type: "button", className: "primary-btn", textContent: "打开 GitHub Releases",
          onClick: () => invoke("open_external_url", { url: "https://github.com/Creeper-OF/TokiKey/releases" }).catch((e) => ctx.toast(String(e))),
        }),
      ]));
      return;
    }
    if (res.has_update) {
      box.appendChild(el("p", {
        style: "color: var(--ok, #2fa866); font-weight: 600;",
        textContent: `发现新版本：v${res.latest_version}（当前 v${res.current_version}）`,
      }));
      if (res.release_notes) {
        box.appendChild(el("pre", {
          style: "white-space: pre-wrap; max-height: 200px; overflow: auto; font-size: 12px; padding: 10px; border-radius: 8px; background: rgba(128,128,128,0.12);",
          textContent: res.release_notes.slice(0, 1500),
        }));
      }
      const progWrap = el("div", { className: "form-stack", hidden: true });
      const progFill = el("div", { className: "upd-progress-fill" });
      const progTrack = el("div", { className: "upd-progress-track" }, [progFill]);
      const progText = el("span", { className: "muted", textContent: "准备下载…" });
      progWrap.appendChild(progTrack);
      progWrap.appendChild(progText);
      box.appendChild(progWrap);

      const btnBrowser = el("button", {
        type: "button", className: "secondary-btn", textContent: "浏览器下载",
        onClick: () => invoke("open_external_url", { url: res.download_url || res.release_url }).catch((e) => ctx.toast(String(e))),
      });
      const btnRelease = el("button", {
        type: "button", className: "secondary-btn", textContent: "Release 说明",
        onClick: () => invoke("open_external_url", { url: res.release_url }).catch((e) => ctx.toast(String(e))),
      });
      const btnAuto = el("button", {
        type: "button",
        className: "primary-btn",
        textContent: curChannel === "direct" ? "应用内更新并重启" : "镜像下载并自动重启",
        onClick: async () => {
          btnAuto.disabled = true;
          seg.querySelectorAll("button").forEach((b) => { b.disabled = true; });
          progWrap.hidden = false;
          progFill.style.width = "4%";
          progText.textContent = "正在连接下载源…";

          let unlisten = null;
          const listenFn = window.__TAURI__?.event?.listen;
          if (listenFn) {
            unlisten = await listenFn("update-download-progress", (ev) => {
              const p = ev.payload || {};
              const mb = ((p.downloaded_bytes || 0) / 1048576).toFixed(2);
              if (p.phase === "extracting") {
                progFill.style.width = "100%";
                progText.textContent = `下载完成（${mb} MB），正在校验 SHA-256 / CRC32 并解压…`;
              } else if (p.phase === "restarting") {
                progFill.style.width = "100%";
                progText.textContent = "更新替换完成，正在自动重启新版本…";
              } else if (p.total_bytes > 0) {
                const pct = Math.min(100, Math.round(((p.downloaded_bytes || 0) / p.total_bytes) * 100));
                const totMb = (p.total_bytes / 1048576).toFixed(2);
                progFill.style.width = `${pct}%`;
                progText.textContent = `正在下载：${mb} MB / ${totMb} MB (${pct}%)`;
              } else {
                progFill.style.width = "60%";
                progText.textContent = `正在下载：已接收 ${mb} MB…`;
              }
            });
          }

          try {
            await invoke("download_and_install_update", {
              downloadUrl: res.download_url,
              latestVersion: res.latest_version,
              releaseNotes: res.release_notes || "",
            });
          } catch (err) {
            btnAuto.disabled = false;
            seg.querySelectorAll("button").forEach((b) => { b.disabled = false; });
            progText.textContent = `自动更新失败：${err}`;
            progText.className = "error-text";
          } finally {
            if (typeof unlisten === "function") unlisten();
          }
        },
      });

      box.appendChild(el("div", { className: "row-actions" }, [btnRelease, btnBrowser, btnAuto]));
    } else {
      box.appendChild(el("p", {
        style: "color: var(--ok, #2fa866);",
        textContent: `当前已是最新正式版（v${res.latest_version || res.current_version}），无需更新。`,
      }));
      box.appendChild(el("div", { className: "row-actions" }, [
        el("button", { type: "button", className: "secondary-btn", textContent: "重新检查", onClick: () => runCheck(curChannel) }),
        el("button", { type: "button", className: "primary-btn", textContent: "关闭", onClick: ctx.closeModal }),
      ]));
    }
  }

  async function runCheck(chOverride = null) {
    renderResult(null, null, true);
    try {
      const res = await invoke("check_for_updates", { channel: chOverride || curChannel });
      if (res?.channel) curChannel = res.channel;
      renderResult(res);
    } catch (err) {
      renderResult(null, String(err));
    }
  }

  ctx.openModal("检查更新", box);
  if (initialRes) {
    if (initialRes.channel) curChannel = initialRes.channel;
    renderResult(initialRes);
  } else {
    runCheck(curChannel);
  }
}

function eventToHotkeyString(e) {
  const mods = [];
  if (e.ctrlKey) mods.push("Ctrl");
  if (e.altKey) mods.push("Alt");
  if (e.shiftKey) mods.push("Shift");
  if (e.metaKey) mods.push("Win");

  const code = e.code || "";
  const key = e.key || "";
  if (["Control", "Alt", "Shift", "Meta"].includes(key)) return null;

  let main = "";
  if (code.startsWith("Key") && code.length === 4) main = code.slice(3);
  else if (code.startsWith("Digit") && code.length === 6) main = code.slice(5);
  else if (/^F([1-9]|1[0-2])$/.test(code)) main = code;
  else if (code === "Space") main = "Space";
  else if (code === "Backquote") main = "`";
  else if (code === "Minus") main = "-";
  else if (code === "Equal") main = "=";
  else if (code === "BracketLeft") main = "[";
  else if (code === "BracketRight") main = "]";
  else if (code === "Semicolon") main = ";";
  else if (code === "Quote") main = "'";
  else if (code === "Comma") main = ",";
  else if (code === "Period") main = ".";
  else if (code === "Slash") main = "/";
  else return null;

  if (mods.length === 0 && !/^F([1-9]|1[0-2])$/.test(main)) return null;
  return [...mods, main].join("+");
}

export function openHotkeyModal(ctx) {
  const s = ctx.bootstrap.settings;
  let currentCombo = s.quick_hotkey || "Alt+Shift+K";

  const box = el("div", {
    className: "hotkey-box",
    tabIndex: 0,
    textContent: currentCombo || "（已禁用，点击后按下组合键）",
  });
  const msg = el("p", { className: "muted", textContent: "点击上方虚线框，然后直接按下你想设置的组合键（例如 Alt+Q、Ctrl+Alt+K、F9）。" });

  box.addEventListener("keydown", (e) => {
    e.preventDefault();
    e.stopPropagation();
    if (e.key === "Backspace" || e.key === "Delete") {
      currentCombo = "";
      box.textContent = "（已禁用）";
      return;
    }
    const combo = eventToHotkeyString(e);
    if (combo) {
      currentCombo = combo;
      box.textContent = combo;
      msg.textContent = `已捕获：${combo}，点击下方「保存并启用」生效。`;
    } else {
      msg.textContent = "请搭配 Ctrl / Alt / Shift / Win 修饰键，或单独按 F1-F12。";
    }
  });

  const presets = el("div", { className: "chip-grid" }, [
    "Alt+Shift+K",
    "Ctrl+Alt+K",
    "Alt+Q",
    "Ctrl+Shift+Space",
  ].map((p) =>
    el("button", {
      type: "button",
      className: "chip-btn",
      textContent: p,
      onClick: () => {
        currentCombo = p;
        box.textContent = p;
      },
    })
  ));

  const fTray = el("input", { type: "checkbox", checked: s.close_to_tray !== false });

  const body = el("div", { className: "form-stack" }, [
    el("div", { className: "field" }, [el("label", { textContent: "呼出快捷列表窗口的全局快捷键" }), box]),
    msg,
    el("div", { className: "field" }, [el("label", { textContent: "常用推荐组合" }), presets]),
    el("div", { className: "section-sep" }),
    el("label", { className: "row-between", style: "cursor:pointer" }, [
      el("span", { textContent: "关闭主窗口时最小化到系统托盘后台运行" }),
      fTray,
    ]),
    el("div", { className: "row-actions" }, [
      el("button", {
        type: "button",
        className: "secondary-btn",
        textContent: "禁用快捷键",
        onClick: () => { currentCombo = ""; box.textContent = "（已禁用）"; },
      }),
      el("button", {
        type: "button",
        className: "primary-btn",
        textContent: "保存并启用",
        onClick: async () => {
          try {
            const saved = await invoke("set_quick_hotkey", { hotkey: currentCombo });
            await invoke("update_settings", {
              settings: { ...ctx.bootstrap.settings, quick_hotkey: saved, close_to_tray: fTray.checked },
            });
            ctx.closeModal();
            await ctx.refresh();
            ctx.toast(saved ? `已绑定全局快捷键：${saved}` : "已禁用快捷呼出热键");
          } catch (err) {
            msg.textContent = String(err);
            ctx.toast(String(err));
          }
        },
      }),
    ]),
  ]);

  ctx.openModal("快捷窗口与后台托盘设置", body);
  setTimeout(() => box.focus(), 40);
}
