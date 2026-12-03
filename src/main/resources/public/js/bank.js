// The Bank account page: a PRETEND bank for the simulation. Users pick a made-up bank and move
// play money between it and their trading cash. No real bank details are ever asked for.
import { $, $$, api, money, signedMoney, esc, dateTime, avatar, icon, toast, emit, on } from "./core.js";

const BANK_COLORS = ["#7c5cff", "#14b8a6", "#ff7a45", "#22c55e", "#4f8cff"];
let data = null, direction = "DEPOSIT", visible = false, confirmUnlink = false;

function renderLinkForm() {
  $("#page-bank").innerHTML = `
    <div class="page-head"><div><h2>Bank account</h2>
      <p>Link a pretend bank to add more play money to your trading cash, or move money back out.</p></div></div>
    <div class="bank-grid">
      <div class="panel">
        <div class="panel-head"><h3>Link a bank</h3><span class="sim-chip">Simulation</span></div>
        <div class="choice bank-choice" id="bankChoice">
          ${data.banks.map((b, i) => `<label><input type="radio" name="bank" value="${esc(b)}" ${i === 0 ? "checked" : ""}>
            ${avatar(b, BANK_COLORS[i % BANK_COLORS.length], "sm")}<span>${esc(b)}<small>Starts with ₹5,00,000 of play money</small></span></label>`).join("")}
        </div>
        <label for="bankNick">Nickname (optional)</label>
        <input id="bankNick" maxlength="24" placeholder="For example: Savings">
        <div class="form-actions"><button class="btn-gold" id="linkBank" type="button">Link account</button></div>
      </div>
      <div class="panel">
        <div class="panel-head"><h3>How it works</h3></div>
        <div class="note" style="margin-bottom:14px">${icon("info")}<span>This is part of the simulation. No real bank is connected, and mini-xchange never asks for real account numbers, card numbers or passwords.</span></div>
        <div class="insights">
          <div><span class="muted">1. Pick a bank</span><span>A made-up account number is created for you</span></div>
          <div><span class="muted">2. Add money</span><span>Moves play money into your trading cash</span></div>
          <div><span class="muted">3. Withdraw</span><span>Moves free cash back to the bank</span></div>
          <div><span class="muted">Your returns</span><span>Measured on the money you put in, so adding money never counts as profit</span></div>
        </div>
      </div>
    </div>`;
  $("#linkBank").onclick = async () => {
    try {
      const r = await api("bank/link", { bank: $("input[name=bank]:checked").value, nickname: $("#bankNick").value });
      toast(r.message, "ok");
      load();
    } catch (e) { toast(e.message, "err"); }
  };
}

function renderLinked() {
  const a = data.account;
  const deposits = data.transfers.filter(t => t.type === "DEPOSIT").reduce((s, t) => s + t.amount, 0);
  $("#page-bank").innerHTML = `
    <div class="page-head"><div><h2>Bank account</h2>
      <p>Move play money between your pretend bank and your trading cash.</p></div></div>
    <div class="bank-grid">
      <div style="display:grid;gap:16px">
        <div class="bank-card">
          <div class="top"><div><div class="name">${esc(a.bankName)}</div><div class="nick">${esc(a.nickname)}</div></div><span class="sim-chip">Simulation</span></div>
          <div class="number">•••• •••• ${esc(a.lastFour)}</div>
          <div class="bal"><small>Bank balance</small><b>${money(a.balance)}</b></div>
        </div>
        <div class="panel">
          <div class="panel-head"><h3>Money you've put in</h3></div>
          <div class="put-in">
            <div><span class="muted">Starting cash</span><span>${money(data.startingCash)}</span></div>
            <div><span class="muted">Net from your bank</span><span>${signedMoney(data.netDeposits)}</span></div>
            <div class="total"><span>Total put in</span><span>${money(data.moneyPutIn)}</span></div>
          </div>
          <p class="hint" style="margin-top:10px">Your profit and return are measured against this total, so adding money never counts as profit.</p>
        </div>
        <button class="btn-ghost" id="unlinkBank" type="button">Unlink this bank</button>
      </div>

      <div style="display:grid;gap:16px">
        <div class="panel">
          <div class="panel-head"><h3>Move money</h3></div>
          <div class="seg full" role="group" aria-label="Direction" id="bankDir">
            <button type="button" data-dir="DEPOSIT" aria-pressed="${direction === "DEPOSIT"}">Add to trading</button>
            <button type="button" data-dir="WITHDRAWAL" aria-pressed="${direction === "WITHDRAWAL"}">Withdraw to bank</button>
          </div>
          <label for="bankAmount">Amount (₹)</label>
          <input id="bankAmount" type="number" min="1" step="100" placeholder="0.00">
          <div class="amount-chips">
            <button type="button" data-amt="10000">₹10,000</button><button type="button" data-amt="25000">₹25,000</button>
            <button type="button" data-amt="50000">₹50,000</button><button type="button" data-amt="all">All</button>
          </div>
          <p class="hint" id="bankAvail"></p>
          <button class="btn-gold submit-order" id="bankGo" type="button" style="background:var(--gold);color:var(--gold-ink)"></button>
        </div>
        <div class="panel">
          <div class="panel-head"><h3>Transfers</h3><span class="muted">${data.transfers.length ? `${money(deposits)} added in total` : ""}</span></div>
          ${data.transfers.length ? `<table><thead><tr><th>When</th><th>What</th><th>Bank</th><th class="r">Amount</th></tr></thead><tbody>
            ${data.transfers.map(t => `<tr><td class="muted">${dateTime(t.time)}</td>
              <td>${t.type === "DEPOSIT" ? "Added to trading" : "Withdrawn to bank"}</td><td class="muted">${esc(t.bankName)}</td>
              <td class="r ${t.type === "DEPOSIT" ? "up" : "down"}">${t.type === "DEPOSIT" ? "+" : "−"}${money(t.amount)}</td></tr>`).join("")}
          </tbody></table>` : `<div class="empty">No transfers yet. Add money above to give yourself more buying power.</div>`}
        </div>
      </div>
    </div>`;

  $$("#bankDir button").forEach(b => b.onclick = () => { direction = b.dataset.dir; renderLinked(); });
  $$(".amount-chips button").forEach(b => b.onclick = () => {
    const max = direction === "DEPOSIT" ? a.balance : data.availableCash;
    $("#bankAmount").value = b.dataset.amt === "all" ? Math.min(max, data.maxTransfer).toFixed(2) : b.dataset.amt;
    updateButton();
  });
  $("#bankAmount").oninput = updateButton;
  $("#bankGo").onclick = async () => {
    try {
      const r = await api("bank/transfer", { type: direction, amount: $("#bankAmount").value });
      toast(r.message, "ok");
      emit("portfolio-stale");
      load();
    } catch (e) { toast(e.message, "err"); }
  };
  $("#unlinkBank").onclick = async () => {
    if (!confirmUnlink) {   // ask twice, so one stray click can't unlink
      confirmUnlink = true;
      $("#unlinkBank").textContent = "Click again to unlink (your trading cash stays)";
      return;
    }
    confirmUnlink = false;
    try { toast((await api("bank/unlink", {})).message); load(); } catch (e) { toast(e.message, "err"); }
  };
  updateButton();
}

function updateButton() {
  const amt = Number($("#bankAmount").value) || 0;
  $("#bankAvail").textContent = direction === "DEPOSIT"
    ? `Your bank has ${money(data.account.balance)}.`
    : `You can withdraw up to ${money(data.availableCash)} (cash locked by open buy orders stays).`;
  $("#bankGo").textContent = direction === "DEPOSIT"
    ? (amt > 0 ? `Add ${money(amt)} to trading` : "Add to trading")
    : (amt > 0 ? `Withdraw ${money(amt)}` : "Withdraw to bank");
  $("#bankGo").disabled = amt <= 0;
}

async function load() {
  data = await api("bank");
  data.account ? renderLinked() : renderLinkForm();
}

export function initBank() {
  on("portfolio", (p) => { if (visible && data && data.account && Math.abs(p.availableCash - data.availableCash) > 0.009) { data.availableCash = p.availableCash; if (direction === "WITHDRAWAL") updateButton(); } });
}
export function showBank() { visible = true; confirmUnlink = false; return load(); }
export function hideBank() { visible = false; }
