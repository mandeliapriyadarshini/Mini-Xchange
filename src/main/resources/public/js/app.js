// Start-up and navigation. Each page lives in its own module; this file connects them:
// it reads the address (#/markets/BYTE, #/portfolio, #/u/aisha_invests...) and shows that page.
import { $, $$, api, state, session, fmt, money, pct, cls, esc, ago, avatar, icon, toast, on, emit, logout } from "./core.js";
import { connectLive } from "./live.js";
import { initMarkets, selectStock, selectedSymbol, restyleChart } from "./markets.js";
import { initMap, showMap, hideMap } from "./map.js";
import { initPortfolio, showPortfolio, hidePortfolio } from "./portfolio.js";
import { initCommunity, showCommunity, hideCommunity, initProfile, showProfile, hideProfile, setRequestBadge } from "./community.js";
import { initBank, showBank, hideBank } from "./bank.js";
import { initAlerts, showAlerts, hideAlerts, initHistory, showHistory, initSettings, showSettings } from "./pages.js";

if (!session.token) window.location.href = "/";

// ------------------------------------------------------------ routing
const pages = {
  markets:   { nav: "markets",   show: (arg) => selectStock(arg || selectedSymbol() || state.order[0]) },
  map:       { nav: "map",       show: showMap, hide: hideMap },
  portfolio: { nav: "portfolio", show: showPortfolio, hide: hidePortfolio },
  community: { nav: "community", show: showCommunity, hide: hideCommunity },
  profile:   { nav: "community", show: showProfile, hide: hideProfile },
  bank:      { nav: "bank",      show: showBank, hide: hideBank },
  alerts:    { nav: "alerts",    show: showAlerts, hide: hideAlerts },
  history:   { nav: "history",   show: showHistory },
  settings:  { nav: "settings",  show: showSettings },
};
let current = null;

function route() {
  const [, name = "markets", arg] = location.hash.split("/");   // "#/markets/BYTE" -> markets, BYTE
  const key = name === "u" ? "profile" : pages[name] ? name : "markets";
  if (current && current !== key) pages[current].hide?.();
  current = key;
  $$("[data-page]").forEach(p => p.classList.toggle("hidden", p.dataset.page !== key));
  $$(".nav a").forEach(a => { if (a.dataset.route === pages[key].nav) a.setAttribute("aria-current", "page"); else a.removeAttribute("aria-current"); });
  if (key !== "markets") document.title = "mini-xchange";
  Promise.resolve(pages[key].show(arg ? decodeURIComponent(arg) : undefined)).catch(e => toast(e.message, "err"));
  window.scrollTo({ top: 0 });
}

// ------------------------------------------------------------ ticker tape
function buildTape() {
  const items = state.order.map(sym => `<button class="tape-item" type="button" data-symbol="${sym}"><b>${sym}</b><span data-tp="${sym}"></span><span data-tc="${sym}"></span></button>`).join("");
  $("#tape").innerHTML = items + items;   // twice, so the scroll can loop without a gap
  $("#tape").onclick = (e) => { const b = e.target.closest("[data-symbol]"); if (b) location.hash = "#/markets/" + b.dataset.symbol; };
}
function updateTape() {
  for (const sym of state.order) {
    const s = state.stocks[sym];
    $$(`[data-tp="${sym}"]`).forEach(el => el.textContent = fmt(s.price));
    $$(`[data-tc="${sym}"]`).forEach(el => { el.textContent = pct(s.changePct); el.className = cls(s.changePct); });
  }
}

// ------------------------------------------------------------ portfolio value in the top bar
async function refreshPortfolio() {
  try {
    const p = await api("portfolio");
    state.portfolio = p;
    $("#topValue").textContent = money(p.totalValue);
    $("#topPnl").textContent = pct(p.totalPnlPct);
    $("#topPnl").className = cls(p.totalPnl);
    emit("portfolio", p);
  } catch (ignored) {}
}

// ------------------------------------------------------------ notifications
let lastNotification = 0, firstLoad = true;
const NOTIF_ICON = { ALERT: "bell", FOLLOW_REQUEST: "user-plus", NEW_FOLLOWER: "user-plus", FOLLOW_ACCEPTED: "community" };

async function pollNotifications(full = false) {
  try {
    const r = await api("notifications?after=" + (full ? 0 : lastNotification));
    const badge = $("#bellBadge");
    badge.textContent = r.unread > 9 ? "9+" : r.unread;
    badge.classList.toggle("hidden", !r.unread);
    if (full) renderNotifications(r.items);
    if (!r.items.length) return;
    const newest = r.items[0].id;
    if (!firstLoad && !full) {
      for (const n of r.items.slice().reverse()) {
        toast(n.message, n.type === "ALERT" ? "gold" : "ok");
        emit("notification", n);
        if (n.type === "ALERT") emit("alerts-changed");
        else emit("network-changed");
      }
    }
    lastNotification = Math.max(lastNotification, newest);
    firstLoad = false;
  } catch (ignored) {}
}

function renderNotifications(items) {
  $("#notifList").innerHTML = items.length ? items.map(n => `
    <div class="notif ${n.read ? "" : "unread"}"><span class="ico">${icon(NOTIF_ICON[n.type] || "info")}</span>
      <div>${linkify(esc(n.message))}<time>${ago(n.time)}</time></div></div>`).join("")
    : `<div class="empty">Nothing yet. Price alerts and follow activity show up here.</div>`;
}
/** Turns "@name" into a link to that profile. */
const linkify = (text) => text.replace(/@([A-Za-z0-9_]{3,20})/g, `<a href="#/u/$1">@$1</a>`);

async function refreshRequests() {
  try { setRequestBadge((await api("community/network")).requests.length); } catch (ignored) {}
}

// ------------------------------------------------------------ search (press "/")
let results = [], active = 0;
function openSearch() {
  $("#searchOverlay").classList.remove("hidden");
  $("#searchInput").value = "";
  renderSearch();
  $("#searchInput").focus();
}
function closeSearch() { $("#searchOverlay").classList.add("hidden"); }
function renderSearch() {
  const q = $("#searchInput").value.trim().toLowerCase();
  results = state.order.map(s => state.stocks[s]).filter(s => !q || s.symbol.toLowerCase().includes(q) || s.name.toLowerCase().includes(q) || s.sector.toLowerCase().includes(q)).slice(0, 12);
  active = 0;
  $("#searchResults").innerHTML = results.map((s, i) => `<button type="button" data-symbol="${s.symbol}" aria-selected="${i === 0}">
      <b>${s.symbol}</b><span>${esc(s.name)} <span class="muted">${esc(s.sector)}</span></span><span>${fmt(s.price)}</span><span class="${cls(s.changePct)}">${pct(s.changePct)}</span></button>`).join("")
    || `<div class="empty">No company matches “${esc(q)}”.</div>`;
}
function pick(sym) { closeSearch(); location.hash = "#/markets/" + sym; }

// ------------------------------------------------------------ account
async function loadMe() {
  try {
    state.me = await api("me");
    $("#meBtn").innerHTML = avatar(state.me.displayName, state.me.color);
    $("#myProfileLink").href = "#/u/" + state.me.username;
  } catch (ignored) {}
}

// ------------------------------------------------------------ start
async function start() {
  try { (await api("watchlist")).forEach(s => state.watchlist.add(s)); } catch (ignored) {}
  loadMe();

  on("stocks-ready", () => {
    buildTape();
    initMarkets(); initMap(); initPortfolio(); initCommunity(); initProfile(); initBank(); initAlerts(); initHistory(); initSettings();
    window.addEventListener("hashchange", route);
    route();
  });
  on("tick", updateTape);
  on("portfolio-stale", refreshPortfolio);
  on("me-changed", loadMe);
  on("network-changed", refreshRequests);
  on("theme", restyleChart);
  connectLive(null);

  refreshPortfolio();
  setInterval(refreshPortfolio, 3000);
  pollNotifications();
  setInterval(pollNotifications, 4000);
  refreshRequests();
  setInterval(refreshRequests, 20_000);
}

// ------------------------------------------------------------ top bar wiring
// ☰ button: open or close the sidebar, and remember the choice on this device
function setNav(open) {
  $("#shell").classList.toggle("nav-closed", !open);
  document.documentElement.classList.remove("nav-start-closed");   // only needed for the first paint
  $("#menuBtn").setAttribute("aria-expanded", open);
  $("#menuBtn").setAttribute("aria-label", open ? "Hide the menu" : "Show the menu");
  try { localStorage.setItem("minix_nav", open ? "open" : "closed"); } catch (ignored) {}
}
setNav(!document.documentElement.classList.contains("nav-start-closed"));   // restore the saved choice
$("#menuBtn").onclick = () => setNav($("#shell").classList.contains("nav-closed"));

$("#logoutBtn").onclick = logout;
$("#searchBtn").onclick = openSearch;
$("#searchInput").oninput = renderSearch;
$("#searchInput").onkeydown = (e) => {
  const buttons = $$("#searchResults button");
  if (e.key === "ArrowDown" || e.key === "ArrowUp") {
    e.preventDefault();
    active = (active + (e.key === "ArrowDown" ? 1 : -1) + buttons.length) % Math.max(1, buttons.length);
    buttons.forEach((b, i) => b.setAttribute("aria-selected", i === active));
    buttons[active]?.scrollIntoView({ block: "nearest" });
  } else if (e.key === "Enter" && results[active]) pick(results[active].symbol);
  else if (e.key === "Escape") closeSearch();
};
$("#searchResults").onclick = (e) => { const b = e.target.closest("[data-symbol]"); if (b) pick(b.dataset.symbol); };
$("#searchOverlay").onclick = (e) => { if (e.target.id === "searchOverlay") closeSearch(); };
document.addEventListener("keydown", (e) => {
  const typing = ["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement.tagName);
  if ((e.key === "/" && !typing) || (e.key === "k" && (e.ctrlKey || e.metaKey))) { e.preventDefault(); openSearch(); }
  if (e.key === "Escape") { closeSearch(); $("#notifPanel").classList.add("hidden"); $("#meMenu").classList.add("hidden"); }
});

$("#bellBtn").onclick = async (e) => {
  e.stopPropagation();
  $("#meMenu").classList.add("hidden");
  const panel = $("#notifPanel");
  panel.classList.toggle("hidden");
  if (!panel.classList.contains("hidden")) await pollNotifications(true);
};
$("#markRead").onclick = async () => { await api("notifications/read", {}); pollNotifications(true); };
$("#meBtn").onclick = (e) => { e.stopPropagation(); $("#notifPanel").classList.add("hidden"); $("#meMenu").classList.toggle("hidden"); };
document.addEventListener("click", (e) => {
  if (!e.target.closest(".bell-wrap")) $("#notifPanel").classList.add("hidden");
  if (!e.target.closest(".me-wrap")) $("#meMenu").classList.add("hidden");
  if (e.target.closest("#notifList a, #meMenu a")) { $("#notifPanel").classList.add("hidden"); $("#meMenu").classList.add("hidden"); }
});

start();
