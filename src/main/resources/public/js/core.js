// Shared helpers used by every page. The page only DISPLAYS data: every rule
// (matching, money, privacy) lives in the Java server.

// ------------------------------------------------------------ session
export const session = { token: null, username: null };
try {
  session.token = localStorage.getItem("minix_token");
  session.username = localStorage.getItem("minix_user");
} catch (ignored) {}

/** Everything the pages share. Updated by the live feed and by API calls. */
export const state = {
  stocks: {},            // symbol -> stock JSON (price, open, high, low, sector...)
  order: [],             // symbols in stocks.csv order
  watchlist: new Set(),
  portfolio: null,       // last /api/portfolio answer
  recent: [],            // latest trades, all stocks, newest first
  me: null,              // /api/me
};

// ------------------------------------------------------------ DOM + formatting
export const $ = (sel, root = document) => root.querySelector(sel);
export const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];

const num = new Intl.NumberFormat("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
export const fmt = (n) => n == null || Number.isNaN(n) ? "–" : num.format(n);
export const money = (n) => n == null ? "–" : (n < 0 ? "−₹" : "₹") + num.format(Math.abs(n));
export const signedMoney = (n) => n == null ? "–" : (n > 0 ? "+" : n < 0 ? "−" : "") + "₹" + num.format(Math.abs(n));
export const pct = (n) => n == null ? "–" : (n > 0 ? "+" : n < 0 ? "−" : "") + num.format(Math.abs(n)) + "%";
export const int = (n) => n == null ? "–" : Number(n).toLocaleString("en-IN");
export const cls = (n) => n > 0 ? "up" : n < 0 ? "down" : "";
export const pillCls = (n) => n > 0 ? "pill up" : n < 0 ? "pill down" : "pill flat";
export const clock = (ms) => new Date(ms).toLocaleTimeString("en-GB");
export const dateTime = (ms) => new Date(ms).toLocaleString("en-GB", { day: "numeric", month: "short", hour: "2-digit", minute: "2-digit" });
export const esc = (s) => String(s ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

/** "just now", "4 min ago", "2 h ago", or a date. */
export function ago(ms) {
  const s = Math.max(0, (Date.now() - ms) / 1000);
  if (s < 45) return "just now";
  if (s < 3600) return Math.round(s / 60) + " min ago";
  if (s < 86400) return Math.round(s / 3600) + " h ago";
  return new Date(ms).toLocaleDateString("en-GB", { day: "numeric", month: "short" });
}

export const icon = (name) => `<svg aria-hidden="true"><use href="#i-${name}"/></svg>`;

/** A coloured circle with the person's initials. */
export function avatar(name, color, size = "") {
  const initials = String(name || "?").replace(/[@_]/g, " ").trim().split(/\s+/).map(w => w[0]).slice(0, 2).join("");
  return `<span class="avatar ${size}" style="background:${esc(color || "#7c5cff")}" aria-hidden="true">${esc(initials)}</span>`;
}

// ------------------------------------------------------------ API
/** Calls the Java API. GET for reads; POST sends form fields. Throws with the server's message. */
export async function api(path, fields) {
  const opts = { headers: { "X-Auth-Token": session.token } };
  if (fields) { opts.method = "POST"; opts.body = new URLSearchParams(fields); }
  const res = await fetch("/api/" + path, opts);
  const data = await res.json();
  if (res.status === 401) { logout(); throw new Error(data.error); }
  if (!res.ok) throw new Error(data.error || "Request failed");
  return data;
}

export function logout() {
  fetch("/api/logout", { method: "POST", headers: { "X-Auth-Token": session.token } }).catch(() => {});
  try { localStorage.removeItem("minix_token"); localStorage.removeItem("minix_user"); } catch (ignored) {}
  window.location.href = "/";
}

export function toast(msg, kind = "") {
  const el = document.createElement("div");
  el.className = "toast " + kind;
  el.textContent = msg;
  $("#toasts").appendChild(el);
  setTimeout(() => el.remove(), 5000);
}

// ------------------------------------------------------------ events between modules
// A tiny publish/subscribe: the live feed says "tick", the pages that care listen.
const bus = new EventTarget();
export const emit = (name, detail) => bus.dispatchEvent(new CustomEvent(name, { detail }));
export const on = (name, fn) => bus.addEventListener(name, e => fn(e.detail));

// ------------------------------------------------------------ small SVG charts
/** A sparkline: a tiny line chart of recent prices, green if it ended higher. */
export function sparkline(values, w = 56, h = 22) {
  if (!values || values.length < 2) return `<svg class="spark" width="${w}" height="${h}"></svg>`;
  const lo = Math.min(...values), hi = Math.max(...values), span = (hi - lo) || 1;
  const pts = values.map((v, i) => `${(i / (values.length - 1) * w).toFixed(1)},${(h - 2 - (v - lo) / span * (h - 4)).toFixed(1)}`).join(" ");
  const color = values[values.length - 1] >= values[0] ? "var(--up)" : "var(--down)";
  return `<svg class="spark" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}" aria-hidden="true"><polyline points="${pts}" fill="none" stroke="${color}" stroke-width="1.6" stroke-linejoin="round"/></svg>`;
}

export const SECTOR_COLORS = ["#f5b841", "#7c8cff", "#34d39b", "#ff8a65", "#c084fc", "#38bdf8", "#f472b6", "#a3e635", "#94a3b8"];

/** A donut chart. segments = [{label, value, color}] */
export function donut(segments, size = 170, thickness = 26) {
  const total = segments.reduce((s, x) => s + x.value, 0) || 1;
  const r = (size - thickness) / 2, c = 2 * Math.PI * r;
  let offset = 0;
  const arcs = segments.map(s => {
    const len = s.value / total * c;
    const arc = `<circle r="${r}" cx="${size / 2}" cy="${size / 2}" fill="none" stroke="${s.color}" stroke-width="${thickness}"
      stroke-dasharray="${len} ${c - len}" stroke-dashoffset="${-offset}"><title>${esc(s.label)}</title></circle>`;
    offset += len;
    return arc;
  }).join("");
  return `<svg width="${size}" height="${size}" viewBox="0 0 ${size} ${size}" style="transform:rotate(-90deg)" role="img" aria-label="Allocation chart">${arcs}</svg>`;
}

// ------------------------------------------------------------ chart theme (Lightweight Charts)
export function chartColors() {
  const css = getComputedStyle(document.documentElement);
  const v = (name) => css.getPropertyValue(name).trim();
  return { text: v("--haze"), line: v("--line"), up: v("--up"), down: v("--down"), gold: v("--gold"), bg: v("--dusk") };
}

/** Shared options so every chart shows local time and matches the theme. */
export function baseChartOptions(secondsVisible) {
  const c = chartColors();
  const two = (n) => String(n).padStart(2, "0");
  return {
    layout: { background: { color: "transparent" }, textColor: c.text, fontFamily: "Figtree, system-ui, sans-serif" },
    grid: { vertLines: { color: c.line + "55" }, horzLines: { color: c.line + "55" } },
    rightPriceScale: { borderColor: c.line },
    timeScale: {
      borderColor: c.line, timeVisible: true, secondsVisible,
      // the library works in UTC seconds; show the viewer's local time instead
      tickMarkFormatter: (t) => { const d = new Date(t * 1000); return `${two(d.getHours())}:${two(d.getMinutes())}`; },
    },
    localization: {
      timeFormatter: (t) => new Date(t * 1000).toLocaleTimeString("en-GB"),
      priceFormatter: (p) => fmt(p),
    },
    crosshair: { mode: 0 },
    handleScale: { axisPressedMouseMove: true },
  };
}
