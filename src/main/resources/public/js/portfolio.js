// The Portfolio page, plus PortfolioView: the same dashboard is reused on other people's
// profiles. If they chose "% only", the server has already removed every rupee amount,
// so the view shows percentages wherever an amount is missing.
import {
  $, api, state, fmt, money, signedMoney, pct, int, cls, pillCls, esc, dateTime, ago, on, emit,
  donut, SECTOR_COLORS, baseChartOptions, chartColors,
} from "./core.js";

export class PortfolioView {
  /** @param own true on your own Portfolio page (shows cash details and links) */
  constructor(container, own) {
    this.el = container;
    this.own = own;
    this.chart = null;
    this.el.innerHTML = `
      <div class="panel pf-hero">
        <div class="pf-value" data-slot="hero"></div>
        <div><div class="value-chart" data-slot="chart"></div></div>
      </div>
      <div class="panel strip" data-slot="strip"></div>
      <div class="pf-grid">
        <div class="panel">
          <div class="panel-head"><h3>Holdings</h3><span class="muted" data-slot="positions"></span></div>
          <div style="overflow-x:auto" data-slot="holdings"></div>
        </div>
        <div style="display:grid;gap:16px">
          <div class="panel"><div class="panel-head"><h3>Where the money is</h3></div><div data-slot="alloc"></div></div>
          <div class="panel"><div class="panel-head"><h3>Highlights</h3></div><div class="insights" data-slot="insights"></div></div>
        </div>
      </div>
      <div class="panel" style="margin-top:16px">
        <div class="panel-head"><h3>Recent trades</h3>${own ? `<a class="btn-link" href="#/history">See all trades</a>` : ""}</div>
        <div style="overflow-x:auto" data-slot="trades"></div>
      </div>`;
  }

  slot(name) { return this.el.querySelector(`[data-slot="${name}"]`); }

  /** data = { summary, analytics, history, historyIsPercent, trades } (any may be missing) */
  update(data) {
    if (data.summary) this.renderSummary(data.summary);
    if (data.analytics && data.summary) this.renderAnalytics(data.analytics, data.summary);
    if (data.history) this.renderChart(data.history, data.historyIsPercent);
    if (data.trades) this.renderTrades(data.trades);
  }

  renderSummary(s) {
    const hidden = s.totalValue === undefined;   // amounts removed by the server
    this.invested = s.netInvested ?? 100000;      // the chart's dashed "money put in" line
    this.slot("hero").innerHTML = hidden ? `
        <small>Return on money put in</small>
        <div class="big ${cls(s.totalPnlPct)}">${pct(s.totalPnlPct)}</div>
        <div class="note">${"<svg><use href='#i-eye-off'/></svg>"}<span>This trader shares percentages only, so rupee amounts are hidden.</span></div>
        <div class="lines"><div><span class="muted">Kept as cash</span><b>${fmt(s.cashWeight)}%</b></div></div>`
      : `
        <small>Total value</small>
        <div class="big">${money(s.totalValue)}</div>
        <span class="${pillCls(s.totalPnl)}">${signedMoney(s.totalPnl)} (${pct(s.totalPnlPct)}) on ${money(s.netInvested)} put in</span>
        <div class="lines">
          <div><span class="muted">Since market open</span><b class="${cls(s.dayPnl)}">${signedMoney(s.dayPnl)}</b></div>
          <div><span class="muted">Invested in shares</span><b>${money(s.holdingsValue)}</b></div>
          <div><span class="muted">Cash</span><b>${money(s.cash)}</b></div>
          ${this.own && s.reservedCash > 0 ? `<div><span class="muted">Locked by open buy orders</span><b>${money(s.reservedCash)}</b></div>` : ""}
        </div>`;

    this.slot("positions").textContent = s.holdings.length ? `${s.holdings.length} companies` : "";
    const rows = s.holdings.map(h => `<tr class="link-row" data-symbol="${esc(h.symbol)}">
        <td><span class="sym">${esc(h.symbol)}</span><span class="sub">${esc(h.name)}</span></td>
        ${hidden ? "" : `<td class="r">${int(h.quantity)}${h.reserved ? `<span class="sub">${int(h.reserved)} listed</span>` : ""}</td>`}
        <td class="r">${fmt(h.avgPrice)}</td>
        <td class="r">${fmt(h.lastPrice)}<span class="sub ${cls(h.dayChangePct)}">${pct(h.dayChangePct)} today</span></td>
        ${hidden ? "" : `<td class="r">${money(h.value)}</td>`}
        <td class="r ${cls(h.pnlPct)}">${hidden ? "" : signedMoney(h.pnl) + "<span class='sub'>"}${pct(h.pnlPct)}${hidden ? "" : "</span>"}</td>
        <td class="r"><div class="weight"><i style="width:${Math.max(3, h.weight * 0.9)}px"></i>${fmt(h.weight)}%</div></td>
      </tr>`).join("");
    this.slot("holdings").innerHTML = s.holdings.length ? `<table>
        <thead><tr><th>Stock</th>${hidden ? "" : `<th class="r">Shares</th>`}<th class="r">Avg buy price</th><th class="r">Last price</th>
        ${hidden ? "" : `<th class="r">Value</th>`}<th class="r">Profit / loss</th><th class="r">Weight</th></tr></thead>
        <tbody>${rows}</tbody></table>`
      : `<div class="empty">${this.own ? `No shares yet. <br><a class="btn-link" href="#/markets">Buy your first stock</a>` : "No shares right now: all cash."}</div>`;
    this.slot("holdings").onclick = (e) => {
      const r = e.target.closest("[data-symbol]");
      if (r) location.hash = "#/markets/" + r.dataset.symbol;
    };

    // allocation donut: each sector plus cash
    const segments = s.sectors.map((x, i) => ({ label: x.sector, value: x.weight, color: SECTOR_COLORS[i % SECTOR_COLORS.length] }));
    segments.push({ label: "Cash", value: s.cashWeight, color: chartColors().line });
    this.slot("alloc").innerHTML = `<div class="donut-wrap">${donut(segments)}
        <div class="donut-legend">${segments.filter(x => x.value > 0).map(x =>
          `<div><i style="background:${x.color}"></i><span>${esc(x.label)}</span><b>${fmt(x.value)}%</b></div>`).join("")}</div></div>`;
  }

  renderAnalytics(a, s) {
    const hidden = s.totalValue === undefined;
    const cell = (label, value, klass = "") => `<div><span>${label}</span><b class="${klass}">${value}</b></div>`;
    this.slot("strip").innerHTML = hidden
      ? cell("Return", pct(s.totalPnlPct), cls(s.totalPnlPct)) + cell("Win rate on sells", a.winRate == null ? "–" : fmt(a.winRate) + "%")
        + cell("Trades", int(a.tradeCount)) + cell("Buys / sells", `${a.buys} / ${a.sells}`)
        + cell("Companies owned", a.positions) + cell("Kept as cash", fmt(s.cashWeight) + "%")
      : cell("Cash available", money(s.availableCash)) + cell("Invested", money(s.holdingsValue))
        + cell("Realised profit", signedMoney(a.realisedPnl), cls(a.realisedPnl))
        + cell("Unrealised profit", signedMoney(a.unrealisedPnl), cls(a.unrealisedPnl))
        + cell("Win rate on sells", a.winRate == null ? "–" : fmt(a.winRate) + "%") + cell("Trades", int(a.tradeCount));

    const line = (label, value) => `<div><span class="muted">${label}</span><span>${value}</span></div>`;
    const stock = (x) => x ? `<b>${esc(x.symbol)}</b> <span class="${cls(x.pnlPct)}">${pct(x.pnlPct)}</span>` : "–";
    this.slot("insights").innerHTML =
      line("Best holding", stock(a.best)) + line("Worst holding", stock(a.worst))
      + line("Most traded", a.mostTraded ? `<b>${esc(a.mostTraded)}</b> (${a.mostTradedCount} trades)` : "–")
      + (hidden ? "" : line("Bought in total", money(a.totalBought)) + line("Sold in total", money(a.totalSold)))
      + line("First trade", a.firstTrade ? dateTime(a.firstTrade) : "Not yet");
  }

  renderChart(points, isPercent) {
    if (!this.chart) {
      const c = chartColors();
      this.chart = LightweightCharts.createChart(this.slot("chart"), {
        ...baseChartOptions(false), autoSize: true,
        rightPriceScale: { borderVisible: false },
        handleScroll: false, handleScale: false,
      });
      this.series = this.chart.addAreaSeries({ lineColor: c.gold, topColor: c.gold + "55", bottomColor: c.gold + "00", lineWidth: 2 });
      this.baseline = null;
    }
    // the price axis shows % for traders who hide amounts, rupees otherwise
    this.chart.applyOptions({ localization: { priceFormatter: isPercent ? pct : fmt } });
    this.series.setData(points.map(p => ({ time: p.t, value: p.v })));
    if (this.baseline) this.series.removePriceLine(this.baseline);
    this.baseline = this.series.createPriceLine({ price: isPercent ? 0 : (this.invested ?? 100000), color: chartColors().text, lineStyle: 2, lineWidth: 1,
      axisLabelVisible: false, title: isPercent ? "break-even" : "money put in" });
    this.chart.timeScale().fitContent();
  }

  renderTrades(trades) {
    const hidden = trades.length && trades[0].quantity === undefined;
    this.slot("trades").innerHTML = trades.length ? `<table>
        <thead><tr><th>When</th><th>Stock</th><th>Side</th>${hidden ? "" : `<th class="r">Shares</th>`}<th class="r">Price</th>${hidden ? "" : `<th class="r">Value</th>`}</tr></thead>
        <tbody>${trades.slice(0, 10).map(t => `<tr class="link-row" data-symbol="${esc(t.symbol)}">
          <td class="muted" title="${dateTime(t.time)}">${ago(t.time)}</td><td class="sym">${esc(t.symbol)}</td>
          <td><span class="side-tag ${t.side}">${t.side}</span></td>${hidden ? "" : `<td class="r">${int(t.quantity)}</td>`}
          <td class="r">${fmt(t.price)}</td>${hidden ? "" : `<td class="r">${money(t.value)}</td>`}</tr>`).join("")}</tbody></table>`
      : `<div class="empty">No trades yet.</div>`;
    this.slot("trades").onclick = (e) => {
      const r = e.target.closest("[data-symbol]");
      if (r) location.hash = "#/markets/" + r.dataset.symbol;
    };
  }

  restyle() {
    if (this.chart) { this.chart.remove(); this.chart = null; }
  }

  destroy() {
    if (this.chart) this.chart.remove();
    this.chart = null;
  }
}

// ============================================================ the Portfolio page
let view = null, minutes = 180, visible = false;

async function loadAll() {
  const [analytics, history, trades] = await Promise.all([
    api("portfolio/analytics"), api(`portfolio/history?minutes=${minutes}`), api("mytrades"),
  ]);
  if (!state.portfolio) state.portfolio = await api("portfolio");
  view.update({ summary: state.portfolio, analytics, history, trades });
}

export function initPortfolio() {
  const page = $("#page-portfolio");
  page.innerHTML = `
    <div class="page-head">
      <div><h2>Your portfolio</h2><p>What you own, how it's doing, and how you got here.</p></div>
      <div class="seg" role="group" aria-label="Chart period" id="pfRange">
        <button type="button" data-min="30" aria-pressed="false">30 min</button>
        <button type="button" data-min="60" aria-pressed="false">1 hour</button>
        <button type="button" data-min="180" aria-pressed="true">3 hours</button>
      </div>
    </div>
    <div id="pfView"></div>`;
  view = new PortfolioView($("#pfView"), true);
  page.querySelectorAll("#pfRange button").forEach(b => b.onclick = async () => {
    minutes = Number(b.dataset.min);
    page.querySelectorAll("#pfRange button").forEach(x => x.setAttribute("aria-pressed", x === b));
    view.update({ history: await api(`portfolio/history?minutes=${minutes}`) });
  });
  on("portfolio", (p) => { if (visible) view.update({ summary: p }); });
  setInterval(() => { if (visible) loadAll().catch(() => {}); }, 15_000);
  on("theme", () => { view.restyle(); if (visible) loadAll().catch(() => {}); });
}

export function showPortfolio() {
  visible = true;
  loadAll().catch(e => console.error(e));
}
export function hidePortfolio() { visible = false; }
