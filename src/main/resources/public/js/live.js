// Live updates with Server-Sent Events. The server pushes a message twice a second with
// every stock's price, the new trades, and the order book of the stock we are looking at.
import { state, emit, $ } from "./core.js";

let source = null;
const seen = new Set();   // trade ids already handled (the first message repeats recent trades)

/** (Re)connects, asking for the order book of `symbol`. */
export function connectLive(symbol) {
  if (source) source.close();
  source = new EventSource("/api/stream" + (symbol ? "?symbol=" + encodeURIComponent(symbol) : ""));
  source.onopen = () => setStatus(true);
  source.onerror = () => setStatus(false);   // the browser reconnects by itself
  source.onmessage = (ev) => {
    const msg = JSON.parse(ev.data);
    const first = state.order.length === 0;
    for (const s of msg.stocks) {
      if (!state.stocks[s.symbol]) state.order.push(s.symbol);
      state.stocks[s.symbol] = s;
    }
    // msg.trades is newest first; handle oldest first so charts stay in time order
    const fresh = [];
    for (const t of msg.trades.slice().reverse()) {
      if (seen.has(t.id)) continue;
      seen.add(t.id);
      fresh.push(t);
      state.recent.unshift(t);
    }
    state.recent.length = Math.min(state.recent.length, 60);
    if (seen.size > 5000) seen.clear();
    if (first) emit("stocks-ready");
    emit("tick", { trades: fresh, book: msg.book });
  };
}

function setStatus(on) {
  $("#liveDot").classList.toggle("on", on);
  $("#liveText").textContent = on ? "Live prices" : "Reconnecting…";
}
