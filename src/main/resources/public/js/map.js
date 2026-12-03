// The Market map: every company as a tile, grouped by sector, coloured by how much it moved.
import { $, state, fmt, pct, int, cls, esc, on } from "./core.js";

let visible = false, lastDraw = 0;

/** -3% or worse = deep red, 0 = neutral indigo, +3% or better = deep green. */
function tileColor(change) {
  const t = Math.max(-1, Math.min(1, change / 3));
  const mix = (a, b, f) => a.map((v, i) => Math.round(v + (b[i] - v) * f));
  const neutral = [44, 42, 80], green = [26, 160, 114], red = [190, 52, 60];
  const [r, g, b] = t >= 0 ? mix(neutral, green, t) : mix(neutral, red, -t);
  return `rgb(${r},${g},${b})`;
}

function draw() {
  const page = $("#page-map");
  const stocks = state.order.map(s => state.stocks[s]);
  if (!stocks.length) return;
  const bySector = {};
  for (const s of stocks) (bySector[s.sector] ??= []).push(s);
  const avg = (list) => list.reduce((t, s) => t + s.changePct, 0) / list.length;
  const sectors = Object.entries(bySector).sort((a, b) => avg(b[1]) - avg(a[1]));
  const up = stocks.filter(s => s.changePct > 0).length, down = stocks.filter(s => s.changePct < 0).length;

  const list = (title, items, value) => `<div class="panel"><div class="panel-head"><h3>${title}</h3></div>
      <table><tbody>${items.map(s => `<tr class="link-row" data-symbol="${esc(s.symbol)}">
        <td><span class="sym">${esc(s.symbol)}</span><span class="sub">${esc(s.name)}</span></td>
        <td class="r">${fmt(s.price)}</td><td class="r">${value(s)}</td></tr>`).join("")}</tbody></table></div>`;
  const byChange = stocks.slice().sort((a, b) => b.changePct - a.changePct);
  const pctCell = (s) => `<span class="${cls(s.changePct)}">${pct(s.changePct)}</span>`;

  page.innerHTML = `
    <div class="page-head">
      <div><h2>Market map</h2><p>All ${stocks.length} companies since the market opened: ${up} up, ${down} down. Sectors doing best are first. Click a tile to trade it.</p></div>
      <div class="legend"><span>−3%</span><span class="scale"></span><span>+3%</span></div>
    </div>
    <div class="heatmap">${sectors.map(([sector, list]) => `
      <div class="panel sector">
        <h3>${esc(sector)} <span class="${cls(avg(list))}">${pct(Math.round(avg(list) * 100) / 100)}</span></h3>
        <div class="tiles">${list.sort((a, b) => b.changePct - a.changePct).map(s => `
          <button class="tile" type="button" data-symbol="${esc(s.symbol)}" style="background:${tileColor(s.changePct)}"
            title="${esc(s.name)}: ${fmt(s.price)}"><b>${esc(s.symbol)}</b><small>${pct(s.changePct)}</small></button>`).join("")}
        </div>
      </div>`).join("")}
    </div>
    <div class="movers">
      ${list("Biggest gainers", byChange.slice(0, 6), pctCell)}
      ${list("Biggest fallers", byChange.slice(-6).reverse(), pctCell)}
      ${list("Most traded", stocks.slice().sort((a, b) => b.volume - a.volume).slice(0, 6), s => int(s.volume) + " shares")}
    </div>`;
  lastDraw = Date.now();
}

export function initMap() {
  $("#page-map").onclick = (e) => {
    const t = e.target.closest("[data-symbol]");
    if (t) location.hash = "#/markets/" + t.dataset.symbol;
  };
  // redraw at most every 2 seconds while visible: the tiles are rebuilt each time
  on("tick", () => { if (visible && Date.now() - lastDraw > 2000) draw(); });
}

export function showMap() { visible = true; draw(); }
export function hideMap() { visible = false; }
