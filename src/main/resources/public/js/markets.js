// The Markets page: stock list, candlestick chart, order ticket, order book, open orders.
import {
  $, $$, api, state, session, fmt, money, pct, int, cls, pillCls, clock, esc, toast, on, emit,
  sparkline, icon, baseChartOptions, chartColors,
} from "./core.js";
import { connectLive } from "./live.js";

const ui = {
  selected: null,
  side: "BUY",
  type: "LIMIT",
  listMode: "all",       // "all" or "watch"
  interval: 15,          // candle size in seconds
  style: "candles",
  sparks: {},            // symbol -> recent closes
  book: null,
  alerts: [],
};

// ============================================================ stock list
function buildList() {
  const box = $("#stockRows");
  box.innerHTML = "";
  const sectors = new Set();
  for (const sym of state.order) {
    const s = state.stocks[sym];
    sectors.add(s.sector);
    const row = document.createElement("div");
    row.className = "srow";
    row.id = "row-" + sym;
    row.dataset.symbol = sym;
    row.innerHTML = `
      <button class="star" type="button" aria-label="Add ${esc(sym)} to watchlist">${icon("star")}</button>
      <div class="name"><span class="sym">${esc(sym)}</span><span>${esc(s.name)}</span></div>
      <div class="spark-slot"></div>
      <div class="px"><b></b><small></small></div>`;
    row.onclick = (e) => {
      if (e.target.closest(".star")) { toggleWatch(sym); return; }
      location.hash = "#/markets/" + sym;
    };
    box.appendChild(row);
  }
  const select = $("#sectorFilter");
  [...sectors].sort().forEach(sec => select.insertAdjacentHTML("beforeend", `<option>${esc(sec)}</option>`));
  updateRows();
  applyFilter();
}

function updateRows() {
  for (const sym of state.order) {
    const s = state.stocks[sym], row = $("#row-" + sym);
    if (!row) continue;
    const old = Number(row.dataset.price || s.price);
    if (s.price !== old) {
      row.classList.remove("flash-up", "flash-down");
      void row.offsetWidth;   // restart the CSS animation
      row.classList.add(s.price > old ? "flash-up" : "flash-down");
    }
    row.dataset.price = s.price;
    row.querySelector(".px b").textContent = fmt(s.price);
    const ch = row.querySelector(".px small");
    ch.textContent = pct(s.changePct);
    ch.className = cls(s.changePct);
    row.querySelector(".star").classList.toggle("on", state.watchlist.has(sym));
    row.classList.toggle("selected", sym === ui.selected);
  }
}

function drawSparks() {
  for (const sym of state.order) {
    const slot = $("#row-" + sym + " .spark-slot");
    if (slot) slot.innerHTML = sparkline(ui.sparks[sym]);
  }
}

export async function refreshSparks() {
  try { ui.sparks = await api("sparklines"); drawSparks(); } catch (ignored) {}
}

function applyFilter() {
  const q = $("#listFilter").value.trim().toLowerCase();
  const sector = $("#sectorFilter").value;
  let shown = 0;
  for (const sym of state.order) {
    const s = state.stocks[sym];
    const ok = (ui.listMode === "all" || state.watchlist.has(sym))
      && (!sector || s.sector === sector)
      && (!q || sym.toLowerCase().includes(q) || s.name.toLowerCase().includes(q));
    $("#row-" + sym).classList.toggle("hidden", !ok);
    if (ok) shown++;
  }
  let empty = $("#listEmpty");
  if (!empty) {
    empty = document.createElement("div");
    empty.id = "listEmpty";
    empty.className = "empty";
    $("#stockRows").appendChild(empty);
  }
  empty.classList.toggle("hidden", shown > 0);
  empty.innerHTML = ui.listMode === "watch" && state.watchlist.size === 0
    ? "Your watchlist is empty.<br>Tap the star next to any stock to keep it here."
    : "No stocks match that filter.";
  $("#watchCount").textContent = state.watchlist.size ? `(${state.watchlist.size})` : "";
}

export async function toggleWatch(sym) {
  const adding = !state.watchlist.has(sym);
  try {
    const r = await api(adding ? "watchlist/add" : "watchlist/remove", { symbol: sym });
    adding ? state.watchlist.add(sym) : state.watchlist.delete(sym);
    toast(r.message, adding ? "gold" : "");
    updateRows(); applyFilter(); renderHeader();
    emit("watchlist-changed");
  } catch (e) { toast(e.message, "err"); }
}

// ============================================================ chart
let chart, candleSeries, volumeSeries, lineSeries, lastBar = null, lastVol = null;

function createChart() {
  const c = chartColors();
  chart = LightweightCharts.createChart($("#chart"), { ...baseChartOptions(ui.interval < 60), autoSize: true });
  candleSeries = chart.addCandlestickSeries({
    upColor: c.up, downColor: c.down, wickUpColor: c.up, wickDownColor: c.down, borderVisible: false,
  });
  lineSeries = chart.addAreaSeries({
    lineColor: c.gold, topColor: c.gold + "40", bottomColor: c.gold + "00", lineWidth: 2, visible: false,
  });
  // volume bars share the bottom 18% of the chart, on their own hidden scale
  volumeSeries = chart.addHistogramSeries({ priceScaleId: "vol", priceFormat: { type: "volume" }, lastValueVisible: false, priceLineVisible: false });
  chart.priceScale("vol").applyOptions({ scaleMargins: { top: 0.82, bottom: 0 } });
  candleSeries.priceScale().applyOptions({ scaleMargins: { top: 0.08, bottom: 0.22 } });
}

/** Called when the theme changes, so the chart picks up the new colours. */
export function restyleChart() {
  if (!chart) return;
  const c = chartColors();
  chart.applyOptions(baseChartOptions(ui.interval < 60));
  candleSeries.applyOptions({ upColor: c.up, downColor: c.down, wickUpColor: c.up, wickDownColor: c.down });
  lineSeries.applyOptions({ lineColor: c.gold, topColor: c.gold + "40", bottomColor: c.gold + "00" });
  loadCandles();
}

function volColor(bar) {
  const c = chartColors();
  return (bar.close >= bar.open ? c.up : c.down) + "66";
}

async function loadCandles() {
  const sym = ui.selected;
  const data = await api(`candles?symbol=${sym}&interval=${ui.interval}&limit=400`);
  if (sym !== ui.selected) return;   // the user picked another stock meanwhile
  const bars = data.candles.map(k => ({ time: k.t, open: k.o, high: k.h, low: k.l, close: k.c }));
  candleSeries.setData(bars);
  lineSeries.setData(bars.map(b => ({ time: b.time, value: b.close })));
  volumeSeries.setData(data.candles.map((k, i) => ({ time: k.t, value: k.v, color: volColor(bars[i]) })));
  lastBar = bars.length ? { ...bars[bars.length - 1] } : null;
  lastVol = lastBar ? { time: lastBar.time, value: data.candles[data.candles.length - 1].v } : null;
  chart.applyOptions({ timeScale: { secondsVisible: ui.interval < 60 } });
  chart.timeScale().scrollToRealTime();
  drawAlertLines();
}

/** A new trade of the selected stock: grow the last candle, or start a new one. */
function addTradeToChart(t) {
  const time = Math.floor(t.time / 1000 / ui.interval) * ui.interval;
  if (!lastBar || time > lastBar.time) {
    lastBar = { time, open: t.price, high: t.price, low: t.price, close: t.price };
    lastVol = { time, value: 0 };
  } else if (time === lastBar.time) {
    lastBar.high = Math.max(lastBar.high, t.price);
    lastBar.low = Math.min(lastBar.low, t.price);
    lastBar.close = t.price;
  } else {
    return;   // older than what is drawn: ignore
  }
  lastVol.value += t.quantity;
  candleSeries.update({ ...lastBar });
  lineSeries.update({ time, value: lastBar.close });
  volumeSeries.update({ ...lastVol, color: volColor(lastBar) });
}

let alertLines = [];
/** Dashed gold lines on the chart at the price of each waiting alert for this stock. */
function drawAlertLines() {
  alertLines.forEach(l => candleSeries.removePriceLine(l));
  alertLines = ui.alerts.filter(a => a.symbol === ui.selected && !a.triggered).map(a =>
    candleSeries.createPriceLine({ price: a.target, color: chartColors().gold, lineStyle: 2, lineWidth: 1, axisLabelVisible: true, title: "alert" }));
}

// ============================================================ header, book, recent trades
function renderHeader() {
  const s = state.stocks[ui.selected];
  if (!s) return;
  $("#selSymbol").textContent = s.symbol;
  $("#selName").textContent = s.name;
  $("#selSector").textContent = s.sector;
  $("#selPrice").textContent = money(s.price);
  $("#selChange").textContent = `${s.price - s.open >= 0 ? "+" : "−"}${fmt(Math.abs(s.price - s.open))} (${pct(s.changePct)})`;
  $("#selChange").className = pillCls(s.changePct);
  $("#selOpen").textContent = fmt(s.open);
  $("#selHigh").textContent = fmt(s.high);
  $("#selLow").textContent = fmt(s.low);
  $("#selVol").textContent = int(s.volume);
  const h = state.portfolio?.holdings.find(x => x.symbol === s.symbol);
  $("#selOwn").innerHTML = h ? `${int(h.quantity)} shares <span class="${cls(h.pnl)}">${pct(h.pnlPct)}</span>` : "None";
  const watching = state.watchlist.has(s.symbol);
  $("#watchBtn").classList.toggle("on", watching);
  $("#watchBtn span").textContent = watching ? "Watching" : "Watch";
  $("#ticketSym").textContent = s.symbol;
  $("#alertSym").textContent = s.symbol;
  document.title = `${s.symbol} ${fmt(s.price)} | Mini-Xchange`;
}

function renderBook() {
  const book = ui.book;
  if (!book) return;
  const maxQty = Math.max(1, ...book.asks.map(l => l.quantity), ...book.bids.map(l => l.quantity));
  const row = (l, side) => `<div class="book-row ${side}" data-price="${l.price}">
      <div class="bar" style="width:${(l.quantity / maxQty * 100).toFixed(1)}%"></div>
      <span>${fmt(l.price)}</span><span>${int(l.quantity)}</span><span>${l.orders}</span></div>`;
  // sellers (asks) highest at the top, so the best (lowest) ask sits right above the spread
  $("#asks").innerHTML = book.asks.slice(0, 8).reverse().map(l => row(l, "ask")).join("") || `<div class="empty">No sellers right now</div>`;
  $("#bids").innerHTML = book.bids.slice(0, 8).map(l => row(l, "bid")).join("") || `<div class="empty">No buyers right now</div>`;
  const a = book.asks[0], b = book.bids[0];
  $("#spread").textContent = a && b ? fmt(a.price - b.price) : "–";
}

function renderRecent() {
  const nameOf = (n) => n === session.username ? "<b>You</b>" : esc(n);
  $("#recentTrades").innerHTML = state.recent.slice(0, 40).map(t => `<tr class="link-row" data-symbol="${esc(t.symbol)}">
      <td class="muted">${clock(t.time)}</td><td class="sym">${esc(t.symbol)}</td>
      <td class="r ${t.side === "BUY" ? "up" : "down"}">${fmt(t.price)}</td><td class="r">${t.quantity}</td>
      <td>${nameOf(t.buyer)}</td><td>${nameOf(t.seller)}</td></tr>`).join("")
    || `<tr><td colspan="6" class="empty">Waiting for the first trade…</td></tr>`;
}

export async function refreshOpenOrders() {
  const orders = await api("orders");
  $("#ordersCount").textContent = orders.length ? ` ${orders.length}` : "";
  $("#openOrders").innerHTML = orders.map(o => `<tr>
      <td class="muted">${o.id}</td><td class="sym">${esc(o.symbol)}</td>
      <td><span class="side-tag ${o.side}">${o.side}</span></td><td>${o.type === "LIMIT" ? "Limit" : "Market"}</td>
      <td class="r">${fmt(o.price)}</td><td class="r">${o.filled} / ${o.quantity}</td>
      <td class="r"><button class="btn-ghost btn-small" data-cancel="${o.id}" type="button">Cancel</button></td></tr>`).join("")
    || `<tr><td colspan="7" class="empty">No open orders. Limit orders that haven't filled yet wait here.</td></tr>`;
}

async function refreshStockAlerts() {
  try { ui.alerts = await api("alerts"); } catch (ignored) { return; }
  const mine = ui.alerts.filter(a => a.symbol === ui.selected);
  const waiting = mine.filter(a => !a.triggered);
  $("#stockAlertsCount").textContent = waiting.length ? ` ${waiting.length}` : "";
  $("#stockAlerts").innerHTML = mine.length ? `<table><tbody>${mine.map(a => `<tr>
      <td>${a.condition === "ABOVE" ? "Rises above" : "Falls below"} <b>${fmt(a.target)}</b></td>
      <td class="muted">${a.triggered ? "Fired at " + fmt(a.triggeredPrice) + ", " + clock(a.triggeredAt) : "Waiting"}</td>
      <td class="r"><button class="btn-ghost btn-small" data-del-alert="${a.id}" type="button">Delete</button></td></tr>`).join("")}</tbody></table>`
    : `<div class="empty">No alerts for ${esc(ui.selected)}. Use “Set alert” above the chart.</div>`;
  drawAlertLines();
}

// ============================================================ order ticket
function updateEstimate() {
  const s = state.stocks[ui.selected];
  if (!s) return;
  const qty = Number($("#qty").value) || 0;
  const price = ui.type === "LIMIT" ? Number($("#price").value) || 0 : s.price;
  $("#estValue").textContent = (ui.type === "MARKET" ? "≈ " : "") + money(qty * price);
  const p = state.portfolio;
  if (ui.side === "BUY") {
    $("#availLabel").textContent = "Cash available";
    $("#availValue").textContent = p ? money(p.availableCash) : "–";
  } else {
    const h = p?.holdings.find(x => x.symbol === s.symbol);
    $("#availLabel").textContent = "Shares you can sell";
    $("#availValue").textContent = h ? int(h.quantity - h.reserved) : "0";
  }
}

function setSide(side) {
  ui.side = side;
  $$(".ticket [data-side]").forEach(b => b.setAttribute("aria-pressed", b.dataset.side === side));
  const btn = $("#submitOrder");
  btn.className = "submit-order " + side.toLowerCase();
  btn.textContent = `${side === "BUY" ? "Buy" : "Sell"} ${ui.selected || ""}`;
  updateEstimate();
}

function setType(type) {
  ui.type = type;
  $$("#typeSeg button").forEach(b => b.setAttribute("aria-pressed", b.dataset.type === type));
  $("#priceWrap").classList.toggle("hidden", type === "MARKET");
  $("#typeHint").textContent = type === "LIMIT" ? "Waits for your price" : "Trades now at the best price";
  updateEstimate();
}

/** 10% / 25% / 50% / Max of what you can afford (buy) or own (sell). */
function quickQty(frac) {
  const s = state.stocks[ui.selected], p = state.portfolio;
  if (!s || !p) return;
  let max;
  if (ui.side === "BUY") {
    const price = ui.type === "LIMIT" ? Number($("#price").value) || s.price : s.price * 1.01;
    max = Math.floor(p.availableCash / price);
  } else {
    const h = p.holdings.find(x => x.symbol === s.symbol);
    max = h ? h.quantity - h.reserved : 0;
  }
  $("#qty").value = Math.max(frac === 1 ? max : Math.floor(max * frac), max > 0 ? 1 : 0);
  updateEstimate();
}

async function submitOrder() {
  const fields = { symbol: ui.selected, side: ui.side, type: ui.type, quantity: $("#qty").value };
  if (ui.type === "LIMIT") fields.price = $("#price").value;
  const btn = $("#submitOrder");
  btn.disabled = true;
  try {
    const r = await api("orders", fields);
    toast(r.message, r.filled > 0 ? "ok" : "");
    emit("portfolio-stale");
    await refreshOpenOrders();
  } catch (e) {
    toast(e.message, "err");   // e.g. "Insufficient funds: ..." from InsufficientFundsException
  } finally {
    btn.disabled = false;
  }
}

// ============================================================ selecting a stock
export async function selectStock(sym) {
  if (!state.stocks[sym]) sym = state.order[0];
  if (sym === ui.selected) return;
  ui.selected = sym;
  ui.book = null;
  $("#price").value = state.stocks[sym].price.toFixed(2);
  $("#alertPop").classList.add("hidden");
  connectLive(sym);   // reconnect so the server sends this stock's order book
  updateRows(); renderHeader(); setSide(ui.side);
  $("#row-" + sym)?.scrollIntoView({ block: "nearest" });
  await Promise.all([loadCandles(), refreshStockAlerts()]);
}

export function selectedSymbol() { return ui.selected; }

// ============================================================ setup
export function initMarkets() {
  buildList();
  createChart();

  on("tick", ({ trades, book }) => {
    if (book && book.symbol === ui.selected) { ui.book = book; renderBook(); }
    for (const t of trades) if (t.symbol === ui.selected) addTradeToChart(t);
    updateRows(); renderHeader(); renderRecent(); updateEstimate();
    if (trades.some(t => t.buyer === session.username || t.seller === session.username)) {
      toast("One of your orders just traded.", "ok");
      emit("portfolio-stale");
      refreshOpenOrders().catch(() => {});
    }
  });
  on("portfolio", () => { renderHeader(); updateEstimate(); });
  on("alerts-changed", () => refreshStockAlerts());
  on("watchlist-changed", () => { updateRows(); applyFilter(); });

  $$(".stock-list [data-list]").forEach(b => b.onclick = () => {
    ui.listMode = b.dataset.list;
    $$(".stock-list [data-list]").forEach(x => x.setAttribute("aria-pressed", x === b));
    applyFilter();
  });
  $("#listFilter").oninput = applyFilter;
  $("#sectorFilter").onchange = applyFilter;

  $$("#intervalSeg button").forEach(b => b.onclick = () => {
    ui.interval = Number(b.dataset.interval);
    $$("#intervalSeg button").forEach(x => x.setAttribute("aria-pressed", x === b));
    loadCandles();
  });
  $$("#styleSeg button").forEach(b => b.onclick = () => {
    ui.style = b.dataset.style;
    $$("#styleSeg button").forEach(x => x.setAttribute("aria-pressed", x === b));
    candleSeries.applyOptions({ visible: ui.style === "candles" });
    lineSeries.applyOptions({ visible: ui.style === "line" });
  });

  $$(".tabs [data-tab]").forEach(b => b.onclick = () => {
    $$(".tabs [data-tab]").forEach(x => x.setAttribute("aria-selected", x === b));
    $$("[data-tabpanel]").forEach(p => p.classList.toggle("hidden", p.dataset.tabpanel !== b.dataset.tab));
  });

  $$(".ticket [data-side]").forEach(b => b.onclick = () => setSide(b.dataset.side));
  $$("#typeSeg button").forEach(b => b.onclick = () => setType(b.dataset.type));
  $$("#quick button").forEach(b => b.onclick = () => quickQty(Number(b.dataset.frac)));
  $("#qty").oninput = updateEstimate;
  $("#price").oninput = updateEstimate;
  $("#submitOrder").onclick = submitOrder;

  // clicking a level in the order book copies its price into the ticket
  $("#asks").onclick = $("#bids").onclick = (e) => {
    const r = e.target.closest(".book-row");
    if (r) { setType("LIMIT"); $("#price").value = r.dataset.price; updateEstimate(); }
  };
  $("#recentTrades").onclick = (e) => {
    const r = e.target.closest("[data-symbol]");
    if (r) location.hash = "#/markets/" + r.dataset.symbol;
  };
  $("#openOrders").onclick = async (e) => {
    const id = e.target.dataset.cancel;
    if (!id) return;
    try {
      const r = await api("orders/cancel", { id });
      toast(r.message);
      emit("portfolio-stale");
      await refreshOpenOrders();
    } catch (err) { toast(err.message, "err"); }
  };
  $("#stockAlerts").onclick = async (e) => {
    const id = e.target.dataset.delAlert;
    if (!id) return;
    try { toast((await api("alerts/delete", { id })).message); emit("alerts-changed"); } catch (err) { toast(err.message, "err"); }
  };

  $("#watchBtn").onclick = () => toggleWatch(ui.selected);
  $("#alertBtn").onclick = () => {
    const pop = $("#alertPop");
    pop.classList.toggle("hidden");
    const p = state.stocks[ui.selected].price;
    $("#alertCond").value = "ABOVE";
    $("#alertTarget").value = (p * 1.01).toFixed(2);
    if (!pop.classList.contains("hidden")) $("#alertTarget").focus();
  };
  $("#alertCond").onchange = () => {
    const p = state.stocks[ui.selected].price;
    $("#alertTarget").value = (p * ($("#alertCond").value === "ABOVE" ? 1.01 : 0.99)).toFixed(2);
  };
  $("#alertCancel").onclick = () => $("#alertPop").classList.add("hidden");
  $("#alertSave").onclick = async () => {
    try {
      const a = await api("alerts", { symbol: ui.selected, condition: $("#alertCond").value, target: $("#alertTarget").value });
      toast(`Alert set: ${a.symbol} ${a.condition === "ABOVE" ? "above" : "below"} ${fmt(a.target)}.`, "gold");
      $("#alertPop").classList.add("hidden");
      emit("alerts-changed");
    } catch (e) { toast(e.message, "err"); }
  };

  refreshSparks();
  setInterval(refreshSparks, 30_000);
  refreshOpenOrders().catch(() => {});
}
