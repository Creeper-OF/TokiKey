// Crisp 1.25px Fluent vector icons matching Blink v2's IconPainter style

export const ICONS = {
  search: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.35" stroke-linecap="round"><circle cx="7" cy="7" r="4.6"/><path d="M10.6 10.6L14 14"/></svg>`,
  palette: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"><path d="M8 2a6 6 0 1 0 0 12h1.2a1.6 1.6 0 0 0 1.2-2.7 1.3 1.3 0 0 1 1-2.2H12A2 2 0 0 0 14 7.1 5.6 5.6 0 0 0 8 2Z"/><circle cx="5.4" cy="6.6" r=".8" fill="currentColor" stroke="none"/><circle cx="8.2" cy="5.1" r=".8" fill="currentColor" stroke="none"/><circle cx="10.9" cy="6.6" r=".8" fill="currentColor" stroke="none"/></svg>`,
  sync: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.35" stroke-linecap="round" stroke-linejoin="round"><path d="M13.2 7.2A5.3 5.3 0 0 0 3.7 5M2.8 8.8A5.3 5.3 0 0 0 12.3 11"/><path d="M13.5 3.8v3.4h-3.4M2.5 12.2V8.8h3.4"/></svg>`,
  lock: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"><rect x="3.2" y="7" width="9.6" height="6.8" rx="1.6"/><path d="M5.5 7V5.2a2.5 2.5 0 0 1 5 0V7"/></svg>`,
  min: `<svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.15"><path d="M1 6h10"/></svg>`,
  max: `<svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.15"><rect x="1.5" y="1.5" width="9" height="9" rx="1"/></svg>`,
  close: `<svg viewBox="0 0 12 12" fill="none" stroke="currentColor" stroke-width="1.2" stroke-linecap="round"><path d="M2 2l8 8M10 2l-8 8"/></svg>`,
  copy: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round"><rect x="5.5" y="5.5" width="8" height="8" rx="1.5"/><path d="M10.5 5.5V3.7A1.2 1.2 0 0 0 9.3 2.5H3.7A1.2 1.2 0 0 0 2.5 3.7v5.6a1.2 1.2 0 0 0 1.2 1.2h1.8"/></svg>`,
  edit: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"><path d="M11.4 2.6a1.6 1.6 0 0 1 2.2 2.2L6.2 12.2 3 13l.8-3.2 7.6-7.2Z"/></svg>`,
  save: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"><path d="M3 2.8A1.3 1.3 0 0 1 4.3 1.5h6.2l3 3v8.7a1.3 1.3 0 0 1-1.3 1.3H4.3A1.3 1.3 0 0 1 3 13.2V2.8Z"/><path d="M5.5 1.5v3.8h4.5V1.5M5.2 14.5V9.5h5.6v5"/></svg>`,
  qr: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3"><rect x="2.2" y="2.2" width="4.4" height="4.4" rx=".6"/><rect x="9.4" y="2.2" width="4.4" height="4.4" rx=".6"/><rect x="2.2" y="9.4" width="4.4" height="4.4" rx=".6"/><path d="M9.4 9.4h2.2v2.2H9.4zM12.2 12.2h1.8v1.8h-1.8z"/></svg>`,
  pin: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linejoin="round"><path d="M8 2.2l1.8 3.6 4 .6-2.9 2.8.7 4L8 11.3 4.4 13.2l.7-4-2.9-2.8 4-.6L8 2.2Z"/></svg>`,
  trash: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.3" stroke-linecap="round" stroke-linejoin="round"><path d="M2.8 4.4h10.4M6 4.4V3a1 1 0 0 1 1-1h2a1 1 0 0 1 1 1v1.4M4.4 4.4l.7 9a1.2 1.2 0 0 0 1.2 1.1h3.4a1.2 1.2 0 0 0 1.2-1.1l.7-9"/></svg>`,
  refresh: `<svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.35" stroke-linecap="round"><path d="M13 8a5 5 0 1 1-1.4-3.5M13 3.2v2.8h-2.8"/></svg>`,
};

export const BLINK_ACCENTS = [
  { name: "Fluent Sky", hex: "#4A9EFF" },
  { name: "Iris Violet", hex: "#8F70FA" },
  { name: "Mint Teal", hex: "#29C29E" },
  { name: "Warm Amber", hex: "#F58F3D" },
  { name: "Rose Coral", hex: "#ED5C8A" },
];

const FALLBACK_SWATCHES = [
  "#4A7BD9", "#7C62D6", "#2C9B84", "#C97D32",
  "#C75A7E", "#4886A8", "#6C7A96", "#558B5B",
];

export function resolveAvatarFallback(item) {
  const label = (item.issuer || item.account || "T").trim();
  let hash = 0;
  for (let i = 0; i < label.length; i++) hash = (hash * 31 + label.charCodeAt(i)) | 0;
  const bg = item.color || FALLBACK_SWATCHES[Math.abs(hash) % FALLBACK_SWATCHES.length];
  const glyph = Array.from(label).slice(0, 2).join("").toUpperCase() || "TK";
  return { bg, glyph };
}

export function formatCodeDisplay(code, tokenType) {
  if (!code) return "------";
  if (tokenType === "steam") return code;
  if (code.length === 6) return `${code.slice(0, 3)} ${code.slice(3)}`;
  if (code.length === 8) return `${code.slice(0, 4)} ${code.slice(4)}`;
  return code;
}

export function isImageDataUrl(str) {
  return typeof str === "string" && str.startsWith("data:image/");
}
