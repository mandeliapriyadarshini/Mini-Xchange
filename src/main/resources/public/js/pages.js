// Smaller pages: Price alerts, Trade history and Settings.
import { $, $$, api, state, session, fmt, money, int, cls, pct, esc, dateTime, ago, avatar, toast, on, emit } from "./core.js";

// ============================================================ PRICE ALERTS
let alertsVisible = false;

async function renderAlerts() {
  const alerts = await api("alerts");
  const waiting = alerts.filter(a => !a.triggered), fired = alerts.filter(a => a.triggered);
  const now = (sym) => state.stocks[sym] ? fmt(state.stocks[sym].price) : "–";
  const distance = (a) => {
    const p = state.stocks[a.symbol]?.price;
    if (!p) return "";
    const d = (a.target - p) / p * 100;
    return `${pct(Math.round(d * 100) / 100)} away`;
  };
  $("#alertLists").innerHTML = `
    <div class="panel" style="margin-bottom:16px">
      <div class="panel-head"><h3>Waiting</h3><span class="muted">${waiting.length}</span></div>
      ${waiting.length ? `<table><thead><tr><th>Stock</th><th>Condition</th><th class="r">Price now</th><th class="r">Distance</th><th>Created</th><th></th></tr></thead><tbody>
        ${waiting.map(a => `<tr><td><a class="sym" href="#/markets/${esc(a.symbol)}">${esc(a.symbol)}</a></td>
          <td>${a.condition === "ABOVE" ? "Rises above" : "Falls below"} <b>${fmt(a.target)}</b></td>
          <td class="r">${now(a.symbol)}</td><td class="r muted">${distance(a)}</td>
          <td class="muted">${ago(a.createdAt)}</td>
          <td class="r"><button class="btn-ghost btn-small" type="button" data-del="${a.id}">Delete</button></td></tr>`).join("")}
      </tbody></table>` : `<div class="empty">No alerts waiting. Create one on the left, or with “Set alert” on any stock.</div>`}
    </div>
    <div class="panel">
      <div class="panel-head"><h3>Fired</h3><span class="muted">${fired.length}</span></div>
      ${fired.length ? `<table><thead><tr><th>Stock</th><th>Condition</th><th class="r">Traded at</th><th>When</th><th></th></tr></thead><tbody>
        ${fired.map(a => `<tr><td><a class="sym" href="#/markets/${esc(a.symbol)}">${esc(a.symbol)}</a></td>
          <td>${a.condition === "ABOVE" ? "Rose above" : "Fell below"} ${fmt(a.target)}</td>
          <td class="r">${fmt(a.triggeredPrice)}</td><td class="muted">${dateTime(a.triggeredAt)}</td>
          <td class="r"><button class="btn-ghost btn-small" type="button" data-del="${a.id}">Remove</button></td></tr>`).join("")}
      </tbody></table>` : `<div class="empty">Alerts that have fired will be listed here.</div>`}
    </div>`;
}

function updateAlertHint() {
  const s = state.stocks[$("#newAlertSym").value];
  $("#newAlertHint").textContent = s ? `${s.name} is at ${fmt(s.price)} right now.` : "";
}

export function initAlerts() {
  $("#page-alerts").innerHTML = `
    <div class="page-head"><div><h2>Price alerts</h2>
      <p>Pick a price and get a notification the moment a stock trades there. Alerts are checked by the server on every trade, so they work even when this tab is closed.</p></div></div>
    <div class="two-col">
      <div class="panel">
        <div class="panel-head"><h3>New alert</h3></div>
        <label for="newAlertSym">Stock</label><select id="newAlertSym"></select>
        <p class="hint" id="newAlertHint"></p>
        <label for="newAlertCond">Notify me when the price</label>
        <select id="newAlertCond"><option value="ABOVE">rises above</option><option value="BELOW">falls below</option></select>
        <label for="newAlertTarget">Price (₹)</label><input id="newAlertTarget" type="number" step="0.05" min="0.05">
        <div class="form-actions"><button class="btn-gold" id="newAlertSave" type="button">Create alert</button></div>
      </div>
      <div id="alertLists"></div>
    </div>`;
  $("#newAlertSym").onchange = () => {
    updateAlertHint();
    const s = state.stocks[$("#newAlertSym").value];
    if (s) $("#newAlertTarget").value = (s.price * ($("#newAlertCond").value === "ABOVE" ? 1.01 : 0.99)).toFixed(2);
  };
  $("#newAlertCond").onchange = $("#newAlertSym").onchange;
  $("#newAlertSave").onclick = async () => {
    try {
      const a = await api("alerts", { symbol: $("#newAlertSym").value, condition: $("#newAlertCond").value, target: $("#newAlertTarget").value });
      toast(`Alert set: ${a.symbol} ${a.condition === "ABOVE" ? "above" : "below"} ${fmt(a.target)}.`, "gold");
      emit("alerts-changed");
    } catch (e) { toast(e.message, "err"); }
  };
  $("#alertLists").onclick = async (e) => {
    const id = e.target.dataset.del;
    if (!id) return;
    try { toast((await api("alerts/delete", { id })).message); emit("alerts-changed"); } catch (err) { toast(err.message, "err"); }
  };
  on("alerts-changed", () => { if (alertsVisible) renderAlerts(); });
  on("notification", (n) => { if (alertsVisible && n.type === "ALERT") renderAlerts(); });
}

export function showAlerts() {
  alertsVisible = true;
  const sel = $("#newAlertSym");
  if (!sel.options.length) {
    sel.innerHTML = state.order.map(s => `<option value="${s}">${s}: ${esc(state.stocks[s].name)}</option>`).join("");
    sel.onchange();
  }
  updateAlertHint();
  renderAlerts().catch(e => toast(e.message, "err"));
}
export function hideAlerts() { alertsVisible = false; }

// ============================================================ TRADE HISTORY
export function initHistory() {
  $("#page-history").innerHTML = `
    <div class="page-head"><div><h2>Trade history</h2><p>Every trade you've made, newest first. Download it to open in Excel.</p></div>
      <button class="btn-gold" id="exportBtn" type="button">Download CSV</button></div>
    <div class="panel" style="overflow-x:auto"><table>
      <thead><tr><th>Time</th><th>Stock</th><th>Side</th><th class="r">Shares</th><th class="r">Price</th><th class="r">Value</th><th>Traded with</th></tr></thead>
      <tbody id="myTrades"></tbody></table></div>`;
  $("#exportBtn").onclick = () => { window.location.href = "/api/export?token=" + encodeURIComponent(session.token); };
}

export async function showHistory() {
  const trades = await api("mytrades");
  $("#myTrades").innerHTML = trades.map(t => `<tr>
      <td class="muted">${new Date(t.time).toLocaleString("en-GB")}</td><td><a class="sym" href="#/markets/${esc(t.symbol)}">${esc(t.symbol)}</a></td>
      <td><span class="side-tag ${t.side}">${t.side}</span></td><td class="r">${int(t.quantity)}</td>
      <td class="r">${fmt(t.price)}</td><td class="r">${money(t.value)}</td><td class="muted">${esc(t.counterparty)}</td></tr>`).join("")
    || `<tr><td colspan="7" class="empty">No trades yet. <a class="btn-link" href="#/markets">Go to Markets</a></td></tr>`;
}

// ============================================================ SETTINGS
const COLORS = ["#7c5cff", "#4f8cff", "#06b6d4", "#14b8a6", "#22c55e", "#eab308", "#ff7a45", "#f43f5e", "#ec4899", "#a855f7", "#94a3b8"];
let settings = null, chosenColor = null;

function preview() {
  const name = $("#setName").value.trim() || session.username;
  $("#setPreview").innerHTML = `${avatar(name, chosenColor, "md")}<div><b>${esc(name)}</b><span class="sub">@${esc(session.username)}</span>
    <span class="sub">${esc($("#setBio").value.trim() || "No bio yet.")}</span></div>`;
}

export function initSettings() {
  $("#page-settings").innerHTML = `
    <div class="page-head"><div><h2>Settings</h2><p>Your public profile, who can see your portfolio, and how Mini-Xchange looks.</p></div></div>
    <div class="settings">
      <div class="panel">
        <div class="panel-head"><h3>Profile</h3></div>
        <p>This is what other traders see in Community.</p>
        <label for="setName">Display name</label><input id="setName" maxlength="30" placeholder="How your name appears">
        <label for="setBio">Bio</label><textarea id="setBio" maxlength="160" placeholder="Your trading style, in a sentence or two"></textarea>
        <p class="hint" id="bioCount"></p>
        <label>Avatar colour</label><div class="swatches" id="swatches"></div>
        <div class="preview-card" id="setPreview"></div>
      </div>

      <div class="panel">
        <div class="panel-head"><h3>Privacy</h3></div>
        <p>Choose who can see your holdings, trades and returns.</p>
        <div class="choice" id="visChoice"></div>
        <label class="switch"><span>Show rupee amounts<small>Off: others see percentages only (weights and % profit), never how much money you have.</small></span>
          <input type="checkbox" id="setAmounts"></label>
        <div class="form-actions"><a class="btn-link" id="viewMine" href="#/u/">View your public profile</a>
          <button class="btn-gold" id="saveProfile" type="button">Save changes</button></div>
      </div>

      <div class="panel">
        <div class="panel-head"><h3>Appearance</h3></div>
        <p>Saved on this device only.</p>
        <div class="seg" role="group" aria-label="Theme" id="themeSeg">
          <button type="button" data-theme="night" aria-pressed="true">Night</button>
          <button type="button" data-theme="day" aria-pressed="false">Day</button>
        </div>
      </div>

      <div class="panel">
        <div class="panel-head"><h3>Password</h3></div>
        <div class="pf-grid" style="grid-template-columns:1fr 1fr;gap:12px">
          <div><label for="oldPw">Current password</label><input id="oldPw" type="password" autocomplete="current-password"></div>
          <div><label for="newPw">New password</label><input id="newPw" type="password" autocomplete="new-password" placeholder="At least 4 characters"></div>
        </div>
        <div class="form-actions"><button class="btn-ghost" id="savePw" type="button">Change password</button></div>
      </div>

      <div class="panel">
        <div class="panel-head"><h3>About</h3></div>
        <p style="margin:0">Mini-Xchange is a paper-trading simulator built in Java for the Object Oriented Programming course.
        All companies and money are made up. Charts use <a href="https://www.tradingview.com/" target="_blank" rel="noopener">TradingView</a> Lightweight Charts.</p>
      </div>
    </div>`;

  $("#swatches").innerHTML = COLORS.map(c => `<button class="swatch" type="button" style="background:${c}" data-color="${c}" aria-label="Colour ${c}"></button>`).join("");
  $("#swatches").onclick = (e) => {
    const b = e.target.closest("[data-color]");
    if (!b) return;
    chosenColor = b.dataset.color;
    $$("#swatches .swatch").forEach(s => s.setAttribute("aria-pressed", s === b));
    preview();
  };
  $("#setName").oninput = preview;
  $("#setBio").oninput = () => { $("#bioCount").textContent = `${$("#setBio").value.length} / 160`; preview(); };

  $("#saveProfile").onclick = async () => {
    try {
      const r = await api("settings", {
        displayName: $("#setName").value, bio: $("#setBio").value, color: chosenColor,
        visibility: $("input[name=vis]:checked").value, showAmounts: $("#setAmounts").checked,
      });
      toast(r.message, "ok");
      emit("me-changed");
      emit("network-changed");
    } catch (e) { toast(e.message, "err"); }
  };
  $("#savePw").onclick = async () => {
    try {
      const r = await api("settings/password", { oldPassword: $("#oldPw").value, newPassword: $("#newPw").value });
      toast(r.message, "ok");
      $("#oldPw").value = $("#newPw").value = "";
    } catch (e) { toast(e.message, "err"); }
  };
  $$("#themeSeg button").forEach(b => b.onclick = () => {
    const day = b.dataset.theme === "day";
    if (day) document.documentElement.dataset.theme = "day"; else delete document.documentElement.dataset.theme;
    try { localStorage.setItem("minix_theme", b.dataset.theme); } catch (ignored) {}
    $$("#themeSeg button").forEach(x => x.setAttribute("aria-pressed", x === b));
    emit("theme");
  });
}

export async function showSettings() {
  settings = await api("settings");
  $("#setName").value = settings.displayName;
  $("#setBio").value = settings.bio;
  $("#bioCount").textContent = `${settings.bio.length} / 160`;
  chosenColor = settings.color;
  $$("#swatches .swatch").forEach(s => s.setAttribute("aria-pressed", s.dataset.color === chosenColor));
  $("#visChoice").innerHTML = settings.visibilityOptions.map(o => `
    <label><input type="radio" name="vis" value="${o.value}" ${o.value === settings.visibility ? "checked" : ""}>
      <span>${esc(o.label)}<small>${esc(o.description)}</small></span></label>`).join("");
  $("#setAmounts").checked = settings.showAmounts;
  $("#viewMine").href = "#/u/" + session.username;
  const day = document.documentElement.dataset.theme === "day";
  $$("#themeSeg button").forEach(x => x.setAttribute("aria-pressed", (x.dataset.theme === "day") === day));
  preview();
}
