// Offline privacy-preserving brand icon resolver & SVG vector renderer (70+ services, parity with Android)
import { isImageDataUrl, resolveAvatarFallback } from "./icons.js";

const TOKEN_SPLIT_RE = /[\s_\-./:@()[\]|,，。·+]+/;

const RULES = [
  { id: "github", name: "GitHub", bg: "#181717", fg: "#FFFFFF", sub: ["github"], exact: ["gh"] },
  { id: "youtube", name: "YouTube", bg: "#FF0000", fg: "#FFFFFF", sub: ["youtube", "油管"], exact: ["yt", "ytb"] },
  { id: "google", name: "Google", bg: "#FFFFFF", fg: "#4285F4", sub: ["google", "gmail", "谷歌", "gcp"], domains: ["gmail.com", "googlemail.com", "google.com"] },
  { id: "microsoft", name: "Microsoft", bg: "#1F242D", fg: "#FFFFFF", sub: ["microsoft", "outlook", "hotmail", "office365", "onedrive", "azure", "微软", "live.com"], exact: ["ms", "msft"], domains: ["outlook.com", "hotmail.com", "live.com", "msn.com", "microsoft.com"] },
  { id: "apple", name: "Apple", bg: "#1D1D1F", fg: "#FFFFFF", sub: ["apple", "icloud", "苹果"], domains: ["icloud.com", "me.com", "mac.com"] },
  { id: "cloudflare", name: "Cloudflare", bg: "#F38020", fg: "#FFFFFF", sub: ["cloudflare", "赛博菩萨"], exact: ["cf"] },
  { id: "steam", name: "Steam", bg: "#171A21", fg: "#FFFFFF", sub: ["steam", "蒸汽平台"] },
  { id: "discord", name: "Discord", bg: "#5865F2", fg: "#FFFFFF", sub: ["discord"], exact: ["dc"] },
  { id: "telegram", name: "Telegram", bg: "#26A5E4", fg: "#FFFFFF", sub: ["telegram", "电报", "纸飞机"], exact: ["tg"] },
  { id: "bilibili", name: "Bilibili", bg: "#FB7299", fg: "#FFFFFF", sub: ["bilibili", "哔哩哔哩", "b站", "小破站"] },
  { id: "x_twitter", name: "X / Twitter", bg: "#0F1419", fg: "#FFFFFF", sub: ["twitter", "推特"], exact: ["x"] },
  { id: "gitlab", name: "GitLab", bg: "#292961", fg: "#FFFFFF", sub: ["gitlab"] },
  { id: "gitee", name: "Gitee", bg: "#C71D23", fg: "#FFFFFF", badge: "G", sub: ["gitee", "码云"] },
  { id: "bitbucket", name: "Bitbucket", bg: "#0052CC", fg: "#FFFFFF", badge: "BB", sub: ["bitbucket"] },
  { id: "aws", name: "AWS", bg: "#232F3E", fg: "#FF9900", sub: ["amazon", "aws", "亚马逊"] },
  { id: "binance", name: "Binance", bg: "#181A20", fg: "#F0B90B", sub: ["binance", "币安"] },
  { id: "okx", name: "OKX", bg: "#111111", fg: "#FFFFFF", sub: ["okx", "okex", "欧易"] },
  { id: "coinbase", name: "Coinbase", bg: "#0052FF", fg: "#FFFFFF", sub: ["coinbase"] },
  { id: "bybit", name: "Bybit", bg: "#1A1C22", fg: "#F7A600", badge: "BY", sub: ["bybit"] },
  { id: "kraken", name: "Kraken", bg: "#5741D9", fg: "#FFFFFF", badge: "KR", sub: ["kraken"] },
  { id: "proton", name: "Proton", bg: "#6D4AFF", fg: "#FFFFFF", sub: ["proton", "protonmail"], domains: ["proton.me", "protonmail.com", "pm.me"] },
  { id: "instagram", name: "Instagram", bg: "#E4405F", fg: "#FFFFFF", sub: ["instagram", "ins"], exact: ["ig"] },
  { id: "reddit", name: "Reddit", bg: "#FF4500", fg: "#FFFFFF", sub: ["reddit"] },
  { id: "twitch", name: "Twitch", bg: "#9146FF", fg: "#FFFFFF", sub: ["twitch"] },
  { id: "nintendo", name: "Nintendo", bg: "#E60012", fg: "#FFFFFF", sub: ["nintendo", "任天堂", "switch"] },
  { id: "xbox", name: "Xbox", bg: "#107C10", fg: "#FFFFFF", sub: ["xbox"] },
  { id: "playstation", name: "PlayStation", bg: "#003791", fg: "#FFFFFF", badge: "PS", sub: ["playstation", "psn", "索尼", "sony"], exact: ["ps", "ps5"] },
  { id: "epic", name: "Epic Games", bg: "#2A2A2A", fg: "#FFFFFF", badge: "EP", sub: ["epicgames", "epic"] },
  { id: "blizzard", name: "Battle.net", bg: "#00AEFF", fg: "#FFFFFF", badge: "BN", sub: ["blizzard", "battle.net", "battlenet", "暴雪", "战网"] },
  { id: "riot", name: "Riot Games", bg: "#D13639", fg: "#FFFFFF", badge: "RT", sub: ["riot", "valorant", "拳头", "瓦罗兰特"] },
  { id: "ubisoft", name: "Ubisoft", bg: "#0070FF", fg: "#FFFFFF", badge: "UB", sub: ["ubisoft", "uplay", "育碧"] },
  { id: "ea", name: "EA", bg: "#FF4747", fg: "#FFFFFF", badge: "EA", sub: ["electronic arts", "origin"], exact: ["ea"] },
  { id: "roblox", name: "Roblox", bg: "#232527", fg: "#FFFFFF", sub: ["roblox"] },
  { id: "mihoyo", name: "miHoYo", bg: "#3B82F6", fg: "#FFFFFF", badge: "米", sub: ["mihoyo", "hoyoverse", "hoyolab", "米哈游", "原神", "星穹铁道", "绝区零"] },
  { id: "openai", name: "OpenAI", bg: "#10A37F", fg: "#FFFFFF", sub: ["openai", "chatgpt"] },
  { id: "claude", name: "Claude", bg: "#D97757", fg: "#FFFFFF", badge: "AI", sub: ["claude", "anthropic"] },
  { id: "vercel", name: "Vercel", bg: "#0A0A0A", fg: "#FFFFFF", sub: ["vercel"] },
  { id: "netlify", name: "Netlify", bg: "#00AD9F", fg: "#FFFFFF", badge: "NL", sub: ["netlify"] },
  { id: "docker", name: "Docker", bg: "#2496ED", fg: "#FFFFFF", badge: "DK", sub: ["docker"] },
  { id: "dropbox", name: "Dropbox", bg: "#0061FF", fg: "#FFFFFF", sub: ["dropbox"] },
  { id: "figma", name: "Figma", bg: "#1E1E1E", fg: "#FFFFFF", sub: ["figma"] },
  { id: "notion", name: "Notion", bg: "#191919", fg: "#FFFFFF", badge: "N", sub: ["notion"] },
  { id: "slack", name: "Slack", bg: "#4A154B", fg: "#FFFFFF", badge: "#", sub: ["slack"] },
  { id: "facebook", name: "Facebook", bg: "#1877F2", fg: "#FFFFFF", badge: "f", sub: ["facebook", "meta", "脸书"], exact: ["fb"] },
  { id: "linkedin", name: "LinkedIn", bg: "#0A66C2", fg: "#FFFFFF", badge: "in", sub: ["linkedin", "领英"] },
  { id: "paypal", name: "PayPal", bg: "#003087", fg: "#FFFFFF", badge: "PP", sub: ["paypal", "贝宝"] },
  { id: "stripe", name: "Stripe", bg: "#635BFF", fg: "#FFFFFF", badge: "S", sub: ["stripe"] },
  { id: "bitwarden", name: "Bitwarden", bg: "#175DDC", fg: "#FFFFFF", sub: ["bitwarden", "vaultwarden"] },
  { id: "onepassword", name: "1Password", bg: "#0094F5", fg: "#FFFFFF", sub: ["1password", "onepassword"] },
  { id: "tailscale", name: "Tailscale", bg: "#1F242D", fg: "#FFFFFF", sub: ["tailscale"] },
  { id: "synology", name: "Synology", bg: "#0068B7", fg: "#FFFFFF", badge: "群", sub: ["synology", "群晖", "dsm"] },
  { id: "fnos", name: "飞牛 fnOS", bg: "#1677FF", fg: "#FFFFFF", sub: ["fnos", "飞牛", "fnnas", "trim"] },
  { id: "baota", name: "宝塔面板", bg: "#20A53A", fg: "#FFFFFF", badge: "宝", sub: ["baota", "aapanel", "宝塔"], exact: ["bt"] },
  { id: "proxmox", name: "Proxmox", bg: "#E57000", fg: "#FFFFFF", badge: "PVE", sub: ["proxmox", "pve"] },
  { id: "aliyun", name: "阿里云", bg: "#FF6A00", fg: "#FFFFFF", badge: "阿", sub: ["aliyun", "alibaba", "alibabacloud", "阿里云", "阿里", "淘宝", "支付宝", "alipay"], domains: ["aliyun.com"] },
  { id: "wechat", name: "微信", bg: "#07C160", fg: "#FFFFFF", sub: ["wechat", "weixin", "微信"] },
  { id: "tencent", name: "腾讯 / QQ", bg: "#0052D9", fg: "#FFFFFF", badge: "腾", sub: ["tencent", "qcloud", "腾讯云", "腾讯", "qq邮箱"], exact: ["qq"], domains: ["qq.com", "foxmail.com"] },
  { id: "huawei", name: "华为", bg: "#CF0A2C", fg: "#FFFFFF", badge: "华", sub: ["huawei", "华为"] },
  { id: "xiaomi", name: "小米", bg: "#FF6900", fg: "#FFFFFF", badge: "mi", sub: ["xiaomi", "小米", "hyperos"], exact: ["mi"] },
  { id: "netease", name: "网易", bg: "#D43C33", fg: "#FFFFFF", badge: "网", sub: ["netease", "网易", "163邮箱", "126邮箱"], domains: ["163.com", "126.com", "yeah.net"] },
  { id: "baidu", name: "百度", bg: "#2932E1", fg: "#FFFFFF", badge: "度", sub: ["baidu", "百度"] },
  { id: "jd", name: "京东", bg: "#E1251B", fg: "#FFFFFF", badge: "JD", sub: ["jingdong", "京东"], exact: ["jd"] },
  { id: "tiktok", name: "抖音 / TikTok", bg: "#161823", fg: "#FFFFFF", badge: "♪", sub: ["tiktok", "douyin", "抖音", "bytedance", "字节"] },
  { id: "feishu", name: "飞书", bg: "#3370FF", fg: "#FFFFFF", badge: "飞", sub: ["feishu", "lark", "飞书"] },
  { id: "mega", name: "MEGA", bg: "#D9272E", fg: "#FFFFFF", badge: "M", sub: ["mega.nz", "mega"] },
  { id: "wordpress", name: "WordPress", bg: "#21759B", fg: "#FFFFFF", badge: "W", sub: ["wordpress"] },
  { id: "npm", name: "npm", bg: "#CB3837", fg: "#FFFFFF", badge: "npm", sub: ["npmjs"], exact: ["npm"] },
  { id: "jetbrains", name: "JetBrains", bg: "#1D1D1F", fg: "#FFFFFF", badge: "JB", sub: ["jetbrains", "intellij"] },
  { id: "oracle", name: "Oracle", bg: "#F80000", fg: "#FFFFFF", badge: "OR", sub: ["oracle", "甲骨文"] },
  { id: "digitalocean", name: "DigitalOcean", bg: "#0080FF", fg: "#FFFFFF", badge: "DO", sub: ["digitalocean"] },
  { id: "zoom", name: "Zoom", bg: "#2D8CFF", fg: "#FFFFFF", badge: "ZM", sub: ["zoom"] },
  { id: "linux_ssh", name: "Linux / SSH", bg: "#2E3440", fg: "#FFFFFF", badge: ">_", sub: ["ssh", "linux", "ubuntu", "debian", "vps", "server", "服务器"] },
];

function matchField(raw) {
  const text = String(raw || "").trim().toLowerCase();
  if (!text) return null;
  const tokens = new Set(text.split(TOKEN_SPLIT_RE).filter(Boolean));
  for (const r of RULES) {
    if (r.exact && r.exact.some((t) => tokens.has(t))) return r;
  }
  let best = null;
  let bestLen = 0;
  for (const r of RULES) {
    for (const kw of r.sub || []) {
      if (kw.length > bestLen && text.includes(kw)) {
        bestLen = kw.length;
        best = r;
      }
    }
  }
  return best;
}

function matchEmailDomain(account) {
  const s = String(account || "").trim().toLowerCase();
  const at = s.lastIndexOf("@");
  if (at < 0 || at >= s.length - 1) return null;
  const domain = s.slice(at + 1);
  for (const r of RULES) {
    if (r.domains && r.domains.some((d) => domain === d || domain.endsWith(`.${d}`))) return r;
  }
  return matchField(domain.split(".")[0]);
}

export function resolveBrandIcon(issuer = "", account = "", group = "", tokenType = "totp") {
  return (
    matchField(issuer) ||
    matchEmailDomain(account) ||
    matchField(account) ||
    matchField(group) ||
    (String(tokenType).toLowerCase() === "steam" ? RULES.find((r) => r.id === "steam") : null) ||
    null
  );
}

const SVG_GLYPHS = {
  github: `<path fill="#FFF" d="M25 44L23 23l14 9c8-3 18-3 26 0l14-9-2 21c6 9 2 25-14 28l2 14H37l2-14C23 69 19 53 25 44Z"/><path d="M38 78c-11 3-12-6-18-7" stroke="#FFF" stroke-width="6.5" stroke-linecap="round" fill="none"/>`,
  google: `<path d="M75 50H50" stroke="#4285F4" stroke-width="13.5"/><path d="M70 33A27 27 0 0 0 26 38" stroke="#EA4335" stroke-width="13.5" fill="none"/><path d="M26 38A27 27 0 0 0 26 62" stroke="#FBBC05" stroke-width="13.5" fill="none"/><path d="M26 62A27 27 0 0 0 70 67" stroke="#34A853" stroke-width="13.5" fill="none"/><path d="M70 67A27 27 0 0 0 76 47" stroke="#4285F4" stroke-width="13.5" fill="none"/>`,
  youtube: `<rect x="16" y="26" width="68" height="48" rx="12" fill="#FFF"/><path d="M43 38l20 12-20 12Z" fill="#FF0000"/>`,
  microsoft: `<rect x="22" y="22" width="25" height="25" fill="#F25022"/><rect x="53" y="22" width="25" height="25" fill="#7FBA00"/><rect x="22" y="53" width="25" height="25" fill="#00A4EF"/><rect x="53" y="53" width="25" height="25" fill="#FFB900"/>`,
  apple: `<path fill="#FFF" d="M50 30q2-12 12-13-1 11-12 13Zm0 5C35 30 22 42 24 58c2 14 13 25 21 24q5-3 10 0c8 1 19-10 21-24 2-16-11-28-26-23Z"/><circle cx="77" cy="51" r="11" fill="#1D1D1F"/>`,
  cloudflare: `<circle cx="50" cy="45" r="16" fill="#FFF"/><circle cx="34" cy="53" r="13" fill="#FFF"/><circle cx="66" cy="54" r="13" fill="#FFF"/><rect x="23" y="52" width="54" height="15" rx="7.5" fill="#FFF"/>`,
  steam: `<circle cx="63" cy="38" r="15" stroke="#FFF" stroke-width="6" fill="none"/><circle cx="63" cy="38" r="6" fill="#FFF"/><circle cx="40" cy="65" r="11" stroke="#FFF" stroke-width="5.5" fill="none"/><path d="M56 45L45 58M18 55l20 9" stroke="#FFF" stroke-width="8.5" stroke-linecap="round"/>`,
  discord: `<path fill="#FFF" d="M27 31q23-7 46 0c7 14 8 30 1 41l-12-4q-12 4-24 0l-12 4c-7-11-6-27 1-41Z"/><circle cx="39" cy="52" r="6.5" fill="#5865F2"/><circle cx="61" cy="52" r="6.5" fill="#5865F2"/>`,
  telegram: `<path fill="#FFF" d="M78 24L19 48l22 8 27-21-20 25 18 16Z"/>`,
  bilibili: `<path d="M34 20l9 11M66 20l-9 11M35 49l7 5M65 49l-7 5" stroke="#FFF" stroke-width="6" stroke-linecap="round"/><rect x="19" y="31" width="62" height="47" rx="10" stroke="#FFF" stroke-width="6.5" fill="none"/>`,
  x_twitter: `<path d="M26 24l48 52" stroke="#FFF" stroke-width="11" stroke-linecap="round"/><path d="M74 24L26 76" stroke="#FFF" stroke-width="8.5" stroke-linecap="round"/>`,
  gitlab: `<path fill="#FC6D26" d="M50 78L20 48l10-26 10 24h20l10-24 10 26Z"/><path fill="#E24329" d="M50 78L38 46h24Z"/>`,
  aws: `<path d="M22 56q28 18 54 0" stroke="#FF9900" stroke-width="8" stroke-linecap="round" fill="none"/><path d="M68 53l10 2-4 11" stroke="#FF9900" stroke-width="7" stroke-linecap="round" fill="none"/><path fill="#FFF" d="M50 24l18 10-18 10-18-10Z"/>`,
  binance: `<path fill="#F0B90B" d="M50 39l11 11-11 11-11-11ZM24 42l8 8-8 8-8-8ZM76 42l8 8-8 8-8-8Z"/><path d="M34 38l16-16 16 16M34 62l16 16 16-16" stroke="#F0B90B" stroke-width="8" fill="none"/>`,
  okx: `<rect x="23" y="23" width="18" height="18" fill="#FFF"/><rect x="59" y="23" width="18" height="18" fill="#FFF"/><rect x="41" y="41" width="18" height="18" fill="#FFF"/><rect x="23" y="59" width="18" height="18" fill="#FFF"/><rect x="59" y="59" width="18" height="18" fill="#FFF"/>`,
  coinbase: `<circle cx="50" cy="50" r="26" stroke="#FFF" stroke-width="13" stroke-dasharray="130 50" transform="rotate(35 50 50)" stroke-linecap="round" fill="none"/>`,
  proton: `<rect x="24" y="26" width="52" height="48" fill="#FFF" opacity=".28"/><path fill="#FFF" d="M24 30l28 24 24-24v44H24Z"/>`,
  instagram: `<rect x="21" y="21" width="58" height="58" rx="16" stroke="#FFF" stroke-width="7.5" fill="none"/><circle cx="50" cy="50" r="13.5" stroke="#FFF" stroke-width="7.5" fill="none"/><circle cx="67" cy="33" r="4.5" fill="#FFF"/>`,
  reddit: `<ellipse cx="50" cy="58" rx="28" ry="20" fill="#FFF"/><path d="M50 38l8-16 12 4" stroke="#FFF" stroke-width="5.5" stroke-linecap="round" fill="none"/><circle cx="73" cy="27" r="6" fill="#FFF"/><circle cx="40" cy="56" r="5.5" fill="#FF4500"/><circle cx="60" cy="56" r="5.5" fill="#FF4500"/>`,
  twitch: `<path fill="#FFF" d="M24 22h54v36L64 72H48L36 82V72H24Z"/><rect x="44" y="36" width="7" height="18" fill="#9146FF"/><rect x="59" y="36" width="7" height="18" fill="#9146FF"/>`,
  nintendo: `<rect x="22" y="22" width="24" height="56" rx="11" stroke="#FFF" stroke-width="7" fill="none"/><circle cx="34" cy="39" r="5.5" fill="#FFF"/><rect x="54" y="22" width="24" height="56" rx="11" fill="#FFF"/><circle cx="66" cy="56" r="5.5" fill="#E60012"/>`,
  xbox: `<circle cx="50" cy="50" r="30" stroke="#FFF" stroke-width="7" fill="none"/><path d="M30 30l40 40M70 30L30 70" stroke="#FFF" stroke-width="8.5" stroke-linecap="round"/>`,
  vercel: `<path fill="#FFF" d="M50 23l28 50H22Z"/>`,
  dropbox: `<path fill="#FFF" d="M35 26l15 10-15 10-15-10Zm30 0l15 10-15 10-15-10ZM35 48l15 10-15 10-15-10Zm30 0l15 10-15 10-15-10Z"/>`,
  figma: `<circle cx="39.5" cy="29" r="10.5" fill="#F24E1E"/><circle cx="60.5" cy="29" r="10.5" fill="#FF7262"/><circle cx="39.5" cy="50" r="10.5" fill="#A259FF"/><circle cx="60.5" cy="50" r="10.5" fill="#1ABCFE"/><circle cx="39.5" cy="71" r="10.5" fill="#0ACF83"/>`,
  openai: `<g stroke="#FFF" stroke-width="5.5" fill="none"><circle cx="65" cy="50" r="13.5"/><circle cx="57.5" cy="63" r="13.5"/><circle cx="42.5" cy="63" r="13.5"/><circle cx="35" cy="50" r="13.5"/><circle cx="42.5" cy="37" r="13.5"/><circle cx="57.5" cy="37" r="13.5"/></g>`,
  wechat: `<ellipse cx="41" cy="43" rx="23" ry="18" fill="#FFF"/><ellipse cx="60" cy="60.5" rx="22" ry="16.5" fill="#FFF" opacity=".9"/><circle cx="34" cy="40" r="3.8" fill="#07C160"/><circle cx="48" cy="40" r="3.8" fill="#07C160"/><circle cx="54" cy="58" r="3.5" fill="#07C160"/><circle cx="66" cy="58" r="3.5" fill="#07C160"/>`,
  bitwarden: `<path d="M25 23h50v31c0 16-25 26-25 26S25 70 25 54Z" stroke="#FFF" stroke-width="7" fill="none"/><path fill="#FFF" d="M50 25h23v28c0 14-23 24-23 24Z"/>`,
  onepassword: `<circle cx="50" cy="50" r="28" stroke="#FFF" stroke-width="9" fill="none"/><rect x="45" y="34" width="10" height="32" rx="4" fill="#FFF"/>`,
  tailscale: `<g fill="#FFF"><circle cx="28" cy="28" r="6.8" opacity=".3"/><circle cx="50" cy="28" r="6.8" opacity=".3"/><circle cx="72" cy="28" r="6.8" opacity=".3"/><circle cx="28" cy="50" r="6.8"/><circle cx="50" cy="50" r="6.8"/><circle cx="72" cy="50" r="6.8"/><circle cx="28" cy="72" r="6.8" opacity=".3"/><circle cx="50" cy="72" r="6.8"/><circle cx="72" cy="72" r="6.8" opacity=".3"/></g>`,
  roblox: `<g transform="rotate(15 50 50)"><rect x="25" y="25" width="50" height="50" rx="5" fill="#FFF"/><rect x="43" y="43" width="14" height="14" fill="#232527"/></g>`,
  fnos: `<path d="M22 30q6 22 28 18 22 4 28-18" stroke="#FFF" stroke-width="9" stroke-linecap="round" fill="none"/><rect x="30" y="50" width="40" height="26" rx="8" fill="#FFF"/><circle cx="42" cy="63" r="4.5" fill="#1677FF"/><circle cx="58" cy="63" r="4.5" fill="#1677FF"/>`,
};

function escapeText(s) {
  return String(s).replace(/[&<>"']/g, (m) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[m]));
}

export function renderBrandSvg(brand) {
  const glyph = SVG_GLYPHS[brand.id];
  const border = brand.bg.toUpperCase() === "#FFFFFF" ? `<rect x="1.5" y="1.5" width="97" height="97" rx="22" stroke="rgba(0,0,0,0.14)" stroke-width="3" fill="none"/>` : "";
  if (glyph) {
    return `<svg viewBox="0 0 100 100" xmlns="http://www.w3.org/2000/svg"><rect width="100" height="100" rx="22" fill="${brand.bg}"/>${glyph}${border}</svg>`;
  }
  const badge = brand.badge || Array.from(brand.name).slice(0, 2).join("").toUpperCase();
  const fs = badge.length >= 3 ? 31 : badge.length === 2 ? 38 : 46;
  return `<svg viewBox="0 0 100 100" xmlns="http://www.w3.org/2000/svg"><rect width="100" height="100" rx="22" fill="${brand.bg}"/><rect width="100" height="50" rx="22" fill="rgba(255,255,255,0.08)"/><text x="50" y="53" text-anchor="middle" dominant-baseline="central" fill="${brand.fg || "#FFF"}" font-family="Segoe UI, system-ui, sans-serif" font-weight="800" font-size="${fs}">${escapeText(badge)}</text>${border}</svg>`;
}

export function renderTokenAvatarHtml(item) {
  if (isImageDataUrl(item.icon)) {
    return `<span class="row-avatar"><img src="${item.icon}" alt="" draggable="false"/></span>`;
  }
  const brand = resolveBrandIcon(item.issuer, item.account, item.group, item.token_type);
  if (brand) {
    return `<span class="row-avatar">${renderBrandSvg(brand)}</span>`;
  }
  const fb = resolveAvatarFallback(item);
  return `<span class="row-avatar" style="background:${escapeText(fb.bg)}">${escapeText(fb.glyph)}</span>`;
}
