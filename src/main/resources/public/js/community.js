// Community: discover traders, follow them (or send a request to private accounts),
// see what the people you follow are trading, the leaderboard, and each trader's profile.
import { $, $$, api, fmt, money, pct, int, cls, esc, ago, avatar, icon, toast, on, emit, session } from "./core.js";
import { PortfolioView } from "./portfolio.js";

let tab = "discover", visible = false, query = "";

// ------------------------------------------------------------ small pieces
function visibilityChip(c) {
  if (c.visibility === "PUBLIC") return `<span class="chip">${icon("globe")}Public</span>`;
  if (c.visibility === "PRIVATE") return `<span class="chip">${icon("lock")}Private</span>`;
  return `<span class="chip">${icon("eye-off")}Only me</span>`;
}

/** The follow button changes with the relationship: Follow / Requested / Following. */
export function followButton(c) {
  if (c.isMe) return `<a class="btn-ghost btn-small" href="#/settings" style="text-decoration:none;border-radius:5px;padding:6px 10px;border:1px solid var(--line)">Edit profile</a>`;
  const label = { NONE: c.visibility === "PUBLIC" ? "Follow" : "Request to follow", REQUESTED: "Requested", FOLLOWING: "Following" }[c.relation];
  const klass = { NONE: "btn-gold", REQUESTED: "requested", FOLLOWING: "following" }[c.relation];
  return `<button type="button" class="follow-btn btn-small ${klass}" data-follow="${esc(c.username)}" data-relation="${c.relation}"
    title="${c.relation === "FOLLOWING" ? "Click to unfollow" : c.relation === "REQUESTED" ? "Click to cancel the request" : ""}">${label}</button>`;
}

/** Handles a click on any follow button inside `root`, then calls `after()` to redraw. */
export function wireFollowButtons(root, after) {
  root.addEventListener("click", async (e) => {
    const b = e.target.closest("[data-follow]");
    if (!b) return;
    const name = b.dataset.follow, rel = b.dataset.relation;
    b.disabled = true;
    try {
      const r = rel === "NONE" ? await api("follow", { username: name }) : await api("unfollow", { username: name });
      toast(rel === "REQUESTED" ? `Cancelled your request to @${name}.` : r.message, rel === "NONE" ? "gold" : "");
      emit("network-changed");
      await after();
    } catch (err) { toast(err.message, "err"); b.disabled = false; }
  });
}

function personCard(c) {
  return `<div class="panel person">
    <div class="person-top" data-profile="${esc(c.username)}">
      ${avatar(c.displayName, c.color, "md")}
      <div class="who"><b>${esc(c.displayName)}</b><span>@${esc(c.username)}</span></div>
      <div style="margin-left:auto">${visibilityChip(c)}</div>
    </div>
    <p class="bio">${esc(c.bio) || "<span class='muted'>No bio yet.</span>"}</p>
    <div class="person-foot">
      ${c.canView
        ? `<div><div class="ret ${cls(c.returnPct)}">${pct(c.returnPct)}</div><span class="muted">${c.positions} companies, ${c.followers} followers</span></div>`
        : `<div><span class="locked">${icon("lock")}Portfolio is private</span><br><span class="muted">${c.followers} followers</span></div>`}
      ${followButton(c)}
    </div>
  </div>`;
}

// ------------------------------------------------------------ tabs
async function renderDiscover() {
  const people = await api("community/discover?q=" + encodeURIComponent(query));
  $("#cmBody").innerHTML = `
    <div style="display:flex;gap:10px;margin-bottom:14px;max-width:420px">
      <input id="cmSearch" placeholder="Search traders by name" value="${esc(query)}" aria-label="Search traders">
    </div>
    ${people.length ? `<div class="people">${people.map(personCard).join("")}</div>`
      : `<div class="panel empty">No traders match “${esc(query)}”.</div>`}`;
  const input = $("#cmSearch");
  input.oninput = () => { clearTimeout(input._t); input._t = setTimeout(() => { query = input.value; renderDiscover().then(() => { const i = $("#cmSearch"); i.focus(); i.setSelectionRange(i.value.length, i.value.length); }); }, 250); };
}

async function renderFeed() {
  const items = await api("community/feed");
  $("#cmBody").innerHTML = `<div class="panel">
    ${items.length ? `<div class="feed">${items.map(i => `
      <div class="feed-item">
        <span data-profile="${esc(i.username)}" style="cursor:pointer">${avatar(i.displayName, i.color, "sm")}</span>
        <div class="what"><a href="#/u/${esc(i.username)}">${esc(i.displayName)}</a>
          ${i.side === "BUY" ? "bought" : "sold"} ${i.quantity !== undefined ? int(i.quantity) + (i.quantity === 1 ? " share of" : " shares of") : ""}
          <a href="#/markets/${esc(i.symbol)}">${esc(i.symbol)}</a> at ${fmt(i.price)}
          ${i.value !== undefined ? `<span class="muted">(${money(i.value)})</span>` : ""}</div>
        <span class="side-tag ${i.side}">${i.side}</span>
        <time title="${new Date(i.time).toLocaleString("en-GB")}">${ago(i.time)}</time>
      </div>`).join("")}</div>`
      : `<div class="empty">Your feed shows the trades of people you follow.<br><button class="btn-link" data-goto="discover" type="button">Find traders to follow</button></div>`}
  </div>`;
}

async function renderLeaderboard() {
  const rows = await api("community/leaderboard");
  $("#cmBody").innerHTML = `<div class="panel">
    <p class="muted" style="margin-bottom:10px;font-size:13px">Ranked by return on the money each trader has put in. Shows you, public traders, and private traders who accepted your request.</p>
    <table><thead><tr><th>Rank</th><th>Trader</th><th class="r">Companies</th><th class="r">Portfolio value</th><th class="r">Return</th></tr></thead>
    <tbody>${rows.map(r => `<tr class="link-row ${r.isMe ? "me" : ""}" data-profile="${esc(r.username)}">
      <td><span class="rank ${r.rank <= 3 ? "top" : ""}">${r.rank}</span></td>
      <td><div style="display:flex;gap:10px;align-items:center">${avatar(r.displayName, r.color, "sm")}<div><b>${esc(r.displayName)}${r.isMe ? " (you)" : ""}</b><span class="sub">@${esc(r.username)}</span></div></div></td>
      <td class="r">${r.positions}</td>
      <td class="r">${r.totalValue == null ? `<span class="muted" title="This trader shares percentages only">hidden</span>` : money(r.totalValue)}</td>
      <td class="r"><b class="${cls(r.returnPct)}">${pct(r.returnPct)}</b></td></tr>`).join("")}</tbody></table>
  </div>`;
}

async function renderPeople() {
  const n = await api("community/network");
  const row = (c, actions) => `<div class="feed-item">
      <span data-profile="${esc(c.username)}" style="cursor:pointer">${avatar(c.displayName, c.color, "md")}</span>
      <div class="what"><a href="#/u/${esc(c.username)}">${esc(c.displayName)}</a> <span class="muted">@${esc(c.username)}</span>
        <span class="sub">${ago(c.since)}</span></div>
      ${actions}</div>`;
  $("#cmBody").innerHTML = `
    <div class="pf-grid" style="grid-template-columns:repeat(auto-fit,minmax(320px,1fr))">
      <div class="panel"><div class="panel-head"><h3>Follow requests</h3><span class="muted">${n.requests.length}</span></div>
        ${n.requests.length ? n.requests.map(c => row(c, `<div style="display:flex;gap:6px">
            <button class="btn-gold btn-small" type="button" data-respond="${esc(c.username)}" data-accept="true">Accept</button>
            <button class="btn-ghost btn-small" type="button" data-respond="${esc(c.username)}" data-accept="false">Decline</button></div>`)).join("")
          : `<div class="empty">No requests waiting. When your account is private, people who want to see your portfolio appear here.</div>`}
      </div>
      <div class="panel"><div class="panel-head"><h3>Your followers</h3><span class="muted">${n.followers.length}</span></div>
        ${n.followers.length ? n.followers.map(c => row(c, `<button class="btn-ghost btn-small" type="button" data-remove="${esc(c.username)}">Remove</button>`)).join("")
          : `<div class="empty">Nobody follows you yet.</div>`}
      </div>
      <div class="panel"><div class="panel-head"><h3>You follow</h3><span class="muted">${n.following.length}</span></div>
        ${n.following.length ? n.following.map(c => row(c, followButton(c))).join("")
          : `<div class="empty">You don't follow anyone yet.<br><button class="btn-link" data-goto="discover" type="button">Find traders</button></div>`}
      </div>
    </div>`;
}

const renderers = { discover: renderDiscover, feed: renderFeed, leaderboard: renderLeaderboard, people: renderPeople };

async function render() {
  $$("#cmTabs [data-cm]").forEach(b => b.setAttribute("aria-selected", b.dataset.cm === tab));
  try { await renderers[tab](); } catch (e) { $("#cmBody").innerHTML = `<div class="panel empty">${esc(e.message)}</div>`; }
}

export function setRequestBadge(count) {
  const b = $("#requestCount");
  b.textContent = count;
  b.classList.toggle("hidden", !count);
  const t = $("#cmPeopleCount");
  if (t) t.textContent = count ? ` ${count}` : "";
}

export function initCommunity() {
  const page = $("#page-community");
  page.innerHTML = `
    <div class="page-head"><div><h2>Community</h2>
      <p>Follow other traders to learn from their moves. Public portfolios are open to everyone; private ones need the owner to accept your request.</p></div></div>
    <div class="panel" style="padding:0 16px;margin-bottom:16px">
      <div class="tabs" id="cmTabs" role="tablist" style="margin:0 -16px;border-bottom:none">
        <button type="button" role="tab" data-cm="discover">Discover</button>
        <button type="button" role="tab" data-cm="feed">Following feed</button>
        <button type="button" role="tab" data-cm="leaderboard">Leaderboard</button>
        <button type="button" role="tab" data-cm="people">Followers and requests<span class="n" id="cmPeopleCount"></span></button>
      </div>
    </div>
    <div id="cmBody"></div>`;
  $$("#cmTabs [data-cm]").forEach(b => b.onclick = () => { location.hash = "#/community/" + b.dataset.cm; });
  wireFollowButtons(page, render);
  page.addEventListener("click", async (e) => {
    const p = e.target.closest("[data-profile]");
    if (p && !e.target.closest("button")) { location.hash = "#/u/" + p.dataset.profile; return; }
    const go = e.target.closest("[data-goto]");
    if (go) { location.hash = "#/community/" + go.dataset.goto; return; }
    const resp = e.target.closest("[data-respond]");
    const rem = e.target.closest("[data-remove]");
    try {
      if (resp) toast((await api("follow/respond", { username: resp.dataset.respond, accept: resp.dataset.accept })).message, "ok");
      else if (rem) toast((await api("followers/remove", { username: rem.dataset.remove })).message);
      else return;
      emit("network-changed");
      render();
    } catch (err) { toast(err.message, "err"); }
  });
  on("network-changed", () => { if (visible) render(); });
  setInterval(() => { if (visible && tab === "feed") render(); }, 10_000);
}

export function showCommunity(sub) {
  visible = true;
  tab = renderers[sub] ? sub : "discover";
  render();
}
export function hideCommunity() { visible = false; }

// ============================================================ one trader's profile (#/u/name)
let profileView = null, profileName = null, profileVisible = false;

async function renderProfile() {
  const page = $("#page-profile");
  let p;
  try { p = await api("profile?username=" + encodeURIComponent(profileName)); }
  catch (e) { page.innerHTML = `<div class="panel empty">${esc(e.message)}<br><a class="btn-link" href="#/community">Back to Community</a></div>`; return; }

  const head = `
    <div class="panel profile-head" style="margin-bottom:16px">
      ${avatar(p.displayName, p.color, "lg")}
      <div>
        <h2>${esc(p.displayName)}</h2>
        <div class="handle">@${esc(p.username)} ${visibilityChip(p)} ${p.followsYou ? `<span class="chip">Follows you</span>` : ""}</div>
        ${p.bio ? `<p class="bio">${esc(p.bio)}</p>` : ""}
        <div class="counts"><span><b>${p.followers}</b> followers</span><span><b>${p.followingCount}</b> following</span>
          ${p.joined ? `<span>Joined ${new Date(p.joined).toLocaleDateString("en-GB", { day: "numeric", month: "long", year: "numeric" })}</span>` : ""}</div>
      </div>
      <div>${followButton(p)}</div>
    </div>`;

  if (!p.canView) {
    if (profileView) { profileView.destroy(); profileView = null; }
    page.innerHTML = head + `<div class="panel lock-panel">${icon("lock")}
      <h3>${p.visibility === "ONLY_ME" ? "This portfolio is hidden" : "This portfolio is private"}</h3>
      <p>${p.visibility === "ONLY_ME" ? `@${esc(p.username)} keeps their portfolio to themselves.`
        : p.relation === "REQUESTED" ? `You asked to follow @${esc(p.username)}. You'll get a notification when they accept.`
        : `Send @${esc(p.username)} a follow request. Once they accept, you'll see their holdings, trades and returns here.`}</p>
      ${p.visibility === "PRIVATE" && p.relation === "NONE" ? followButton(p) : ""}</div>`;
    return;
  }
  // keep the PortfolioView (and its chart) if we are just refreshing the same person
  if (!profileView || page.dataset.user !== p.username || !page.querySelector("#profileView")) {
    if (profileView) profileView.destroy();
    page.innerHTML = head + `<div id="profileView"></div>`;
    profileView = new PortfolioView($("#profileView"), p.isMe);
  } else {
    page.querySelector(".profile-head").outerHTML = head;
  }
  page.dataset.user = p.username;
  profileView.update({ summary: p.portfolio, analytics: p.analytics, history: p.history, historyIsPercent: p.historyIsPercent, trades: p.trades });
}

export function initProfile() {
  wireFollowButtons($("#page-profile"), renderProfile);
  setInterval(() => { if (profileVisible) renderProfile(); }, 8_000);
  on("theme", () => { if (profileView) profileView.restyle(); });
}

export function showProfile(username) {
  profileVisible = true;
  if (username !== profileName && profileView) { profileView.destroy(); profileView = null; }
  profileName = username || session.username;
  renderProfile();
}
export function hideProfile() { profileVisible = false; }
