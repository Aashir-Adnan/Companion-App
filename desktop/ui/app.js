const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const $ = (s) => document.querySelector(s);
const ic = (n, c = "") => `<svg class="i ${c}"><use href="#${n.startsWith("l-") ? n : "i-" + n}"/></svg>`;
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
const reduce = matchMedia("(prefers-reduced-motion: reduce)");
const PAIR_TTL_MS = 120000; // a QR is shown for 2 min, then asks for a fresh one
const tok = (n) => parseFloat(getComputedStyle(document.documentElement).getPropertyValue(n)) || 0; // motion tokens live in tokens.css
const MARK_SMALL = "kon-mark-small.svg";

// ---- model -------------------------------------------------------------
let S = null;                                  // UiState from Rust
let screen = "home", prevScreen = null;        // welcome | home | pair | bt | settings
let pair = { st: "waiting", view: null, known: null, name: "", timer: 0 }; // st: waiting | success | expired
let upd = null;                                // { v, st: avail | busy | fail }
let autostart = false, upToDate = false;
const seen = () => { try { return localStorage.getItem("kon_seen") === "1"; } catch { return true; } };
const markSeen = () => { try { localStorage.setItem("kon_seen", "1"); } catch {} };

// Bluetooth/SoundDeck presentation. c = colour class, b = badge icon.
const BT = {
  ready: { c: "ok", b: "check", t: "Bluetooth ready" },
  off: { c: "warn", b: "power", t: "Bluetooth is off", d: "Turn Bluetooth on", slash: 1 },
  "no-adapter": { c: "dim", b: "warning", t: "No Bluetooth adapter", slash: 1 },
  unsupported: { c: "dim", b: "warning", t: "Not supported here" },
  error: { c: "err", b: "warning", t: "Bluetooth error" },
  wait: { c: "dim", b: "refresh", t: "Starting…" },
};
const SD = {
  connected: { c: "ok", b: "check", t: "Connected" },
  disabled: { c: "warn", b: "power", t: "External control is off" },
  "not-running": { c: "dim", b: "x", t: "Not running" },
};
const col = (c) => ({ ok: "st-ok", warn: "st-warn", err: "st-err", dim: "st-dim" })[c];
const tint = (c) => ({ ok: "tint-ok", warn: "tint-warn", err: "tint-err", dim: "" })[c];
const bt = () => {
  const t = S && S.transports.find((x) => x.name === "bluetooth");
  const st = t ? t.state : "wait";
  const b = BT[st] || BT.error;
  const d = st === "ready" ? t.detail : st === "error" ? t.detail : b.d || "";
  return { st, ...b, d, ready: st === "ready" };
};
const sd = () => SD[S && S.sounddeck] || SD["not-running"];

// ---- pieces ------------------------------------------------------------
const btVis = (big) => {
  const b = bt();
  return `<div class="tile ${tint(b.c)} ${col(b.c)}" style="${big ? "width:96px;height:96px;border-radius:28px" : ""}">${ic("bluetooth", big ? "s48" : "")}${b.slash ? '<i class="slash"></i>' : ""}<span class="badge ${col(b.c)}">${ic(b.b)}</span></div>`;
};
const bar = (l, r = "") => `<div class="bar">${l}<span style="display:flex;gap:4px">${r}</span></div>`;
const back = `<button class="ibtn" data-go="home" aria-label="Back">${ic("l-back")}</button>`;
const btDetail = () => { const b = bt(); return b.d ? `<div class="${b.st === "error" ? "codechip mono" : b.st === "ready" ? "dim mono" : "dim d"}">${esc(b.d)}</div>` : ""; };
// Diagnostics for the Bluetooth screen: newest lines, selectable, with copy + open-log-folder buttons.
const FEATHER = (d) => `<svg class="i" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">${d}</svg>`;
const btLogText = () => { const t = S && S.transports.find((x) => x.name === "bluetooth"); return t ? [...(t.lastError ? ["Last error: " + t.lastError] : []), ...t.events.slice(-15)].join("\n") : ""; };
const btLog = () => {
  const txt = btLogText();
  return `<div class="btlog"><pre class="mono" tabindex="0" aria-label="Bluetooth log">${esc(txt || "No Bluetooth events yet.")}</pre><div class="row"><button class="ibtn sm" data-copy aria-label="Copy log">${FEATHER('<rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>')}</button><button class="ibtn sm" data-logs aria-label="Open log folder">${FEATHER('<path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/>')}</button></div></div>`;
};
const retry = (aria) => `<button class="ibtn acc" data-refresh aria-label="${aria}">${ic("refresh")}</button>`;

function sdTile() {
  const k = S.sounddeck, s = sd();
  const guide = k === "disabled"
    ? `<div class="guide" id="guide" title="Replay"><div class="node" style="--n:0">${ic("soundboard")}</div><div class="wire" style="--n:0"></div><div class="node" style="--n:1">${ic("settings")}</div><div class="wire" style="--n:1"></div><div class="node" style="--n:2"><div class="sw"></div></div></div><div class="dim" style="margin-top:12px;font-size:12px;display:flex;gap:6px;align-items:center">${ic("settings", "s20")} Settings ▸ External control</div>`
    : k === "connected" ? ""
    : `<div class="guide"><div class="node">${ic("desktop")}</div><div class="wire"></div><div class="node shim">${ic("soundboard")}</div></div>`;
  return `<div class="card"><div class="hero"><div class="tile ${tint(s.c)}">${ic("soundboard", "s32")}<span class="badge ${col(s.c)}">${ic(s.b)}</span></div><b>${s.t}</b></div>${guide}</div>`;
}
function banner() {
  if (!upd) return "";
  const t = `<span class="tile sm tint-ok st-ok">${ic("download")}</span>`;
  if (upd.st === "avail") return `<div class="banner arrive">${t}<b>v${esc(upd.v)}</b><button class="ibtn acc sm" data-install aria-label="Install">${ic("download", "s20")}</button><button class="ibtn sm" data-later aria-label="Later">${ic("l-x", "s20")}</button></div>`;
  if (upd.st === "busy") return `<div class="banner">${t}<b>v${esc(upd.v)}</b><i class="prog"></i></div>`;
  return `<div class="banner err arrive"><span class="tile sm tint-err st-err">${ic("warning")}</span><b>Update failed</b><button class="ibtn sm" data-install aria-label="Retry">${ic("refresh", "s20")}</button><button class="ibtn sm" data-later aria-label="Dismiss">${ic("l-x", "s20")}</button></div>`;
}
const ago = (ms) => {
  if (!ms) return "never";
  const m = Math.round((Date.now() - ms) / 60000);
  return m < 1 ? "just now" : m < 60 ? `${m} min ago` : m < 1440 ? `${Math.round(m / 60)} h ago` : `${Math.round(m / 1440)} d ago`;
};
const phoneRows = () => S.phones.map((p) => `<div class="phone" data-id="${esc(p.id)}"><div class="tile sm">${ic("phone")}${p.connected ? '<i class="dot"></i>' : ""}</div><div class="nm">${esc(p.label)}${p.connected ? "" : `<small>${ago(p.lastSeenMs)}</small>`}</div><button class="ibtn sm forget" data-forget="${esc(p.id)}" aria-label="Hold to forget">${ic("trash", "s20")}</button></div>`).join("");

// ---- screens: arrays of [regionKey, html] (fixed keys per screen so regions patch independently) ----
const SCREENS = {
  welcome: () => [
    ["main", `<div class="center welcome"><img src="kon-mark.svg" width="112" height="112" alt="Kön"><div class="nodes"><div class="node" style="--n:0">${ic("soundboard")}${S.sounddeck === "connected" ? `<span class="badge st-ok">${ic("check")}</span>` : ""}</div><div class="wire" style="--n:0"></div><div class="node" style="--n:1">${ic("desktop")}</div><div class="wire" style="--n:1"></div><div class="node" style="--n:2">${ic("phone")}</div></div></div>`],
    ["dock", `<div class="dock"><button class="ibtn acc fab" data-go="pair" aria-label="Pair phone">${ic("pair", "s32")}</button></div>`],
  ],
  home: () => {
    const b = bt();
    return [
      ["bar", bar(`<img class="logo" src="${MARK_SMALL}" alt="Kön">`, `<button class="ibtn" data-go="settings" aria-label="Settings">${ic("settings")}</button>`)],
      ["banner", banner()],
      ["scroll", `<div class="scroll">${sdTile()}<div class="links"><button class="link ic" data-go="bt" aria-label="${esc(b.t)}"><div class="tile sm ${tint(b.c)} ${col(b.c)}" style="position:relative">${ic("bluetooth")}${b.slash ? '<i class="slash" style="width:24px"></i>' : ""}<i class="dot ${b.c === "ok" ? "" : b.c}"></i></div></button><div class="link ic off" aria-label="USB: coming soon"><div class="tile sm">${ic("usb")}</div><span class="pill">soon</span></div></div>${S.phones.length ? `<div class="phones">${phoneRows()}</div>` : `<div class="empty"><button class="ghost" data-go="pair" aria-label="Pair phone">${ic("phone", "s32")}</button></div>`}</div>`],
      ["dock", `<div class="dock"><button class="ibtn acc fab" data-go="pair" aria-label="Pair phone">${ic("pair", "s32")}${b.ready ? "" : `<span class="badge ${col(b.c)}">${ic("warning")}</span>`}</button></div>`],
    ];
  },
  pair: () => {
    const b = bt();
    const top = bar(`<button class="ibtn" data-go="home" aria-label="Close">${ic("l-x")}</button>`, `<button class="link" style="min-height:0;padding:4px 10px;border-radius:99px;gap:8px" data-go="bt" aria-label="Bluetooth"><span class="${col(b.c)}" style="position:relative">${ic("bluetooth", "s20")}<i class="dot ${b.c === "ok" ? "" : b.c}" style="width:8px;height:8px;right:-4px;top:-3px"></i></span></button>`);
    let body;
    if (!b.ready) body = `<div class="center">${btVis(1)}<div class="t">${b.t}</div>${btDetail()}${b.st === "error" || b.st === "off" ? retry("Check again") : ""}</div>`;
    else if (pair.st === "success") body = `<div class="center"><div class="big-ok draw"><svg viewBox="0 0 24 24"><path pathLength="1" d="M5 12.5l4.5 4.5L19 7.5"/></svg></div><div class="t arrive" style="animation-delay:calc(var(--dur-med)*2)">${esc(pair.name)}</div><button class="ibtn acc" data-go="home" aria-label="Done">${ic("check")}</button></div>`;
    else {
      const exp = pair.st === "expired";
      body = `<div class="center" style="gap:0"><div class="qrwrap"><div class="${exp ? "" : "breath"}" style="border-radius:var(--radius-lg)"><div class="qr ${exp ? "stale" : ""}">${pair.view ? pair.view.svg : ""}${exp ? `<button class="ibtn acc" data-newcode aria-label="New code">${ic("refresh", "s32")}</button>` : ""}</div></div></div><div class="expiry" ${exp ? 'style="opacity:.4"' : ""}>${exp ? "" : `<i style="animation-duration:${PAIR_TTL_MS}ms"></i>`}</div></div><div class="xfer" style="padding:var(--space-lg) 0">${ic("desktop")}${exp ? "" : '<span class="dots"><i></i><i></i><i></i></span>'}${ic("phone")}</div>`;
    }
    return [["bar", top], ["body", body]];
  },
  bt: () => {
    const b = bt();
    return [["bar", bar(back)], ["body", `<div class="center">${btVis(1)}<div class="t">${b.t}</div>${btDetail()}${b.st === "error" || b.st === "off" ? retry("Check again") : ""}${b.st === "off" ? '<span class="dots shim"><i></i><i></i><i></i></span>' : ""}${btLog()}</div>`]];
  },
  settings: () => [
    ["bar", bar(back)],
    ["rows", `<div class="row">${ic("power")}<b>Start on login</b><label class="toggle"><input type="checkbox" id="auto" ${autostart ? "checked" : ""}><i></i></label></div><div class="row">${ic("refresh")}<b>v${esc(S.version)}${S.mock ? " · mock" : ""}</b>${upToDate ? `<span class="st-ok draw">${ic("check")}</span>` : ""}<button class="ibtn sm" data-check aria-label="Check for updates">${ic("download", "s20")}</button></div>`],
  ],
};

// ---- render: patch only regions whose html changed ----------------------
function render() {
  if (!S) return;
  if (screen === "home" && !S.phones.length && !seen()) screen = "welcome";
  const view = $("#view"), regs = SCREENS[screen]();
  const changed = prevScreen !== screen;
  const keys = regs.map((r) => r[0]).join();
  if (changed || view.dataset.keys !== keys) {
    view.innerHTML = regs.map(([k, h]) => `<div class="r" data-r="${k}">${h}</div>`).join("");
    view.dataset.keys = keys;
    view.classList.remove("enter"); void view.offsetWidth;
    if (changed) view.classList.add("enter");
  } else {
    for (const [k, h] of regs) {
      const el = view.querySelector(`.r[data-r="${k}"]`);
      if (el.dataset.h === h) continue;
      const tops = new Map([...el.querySelectorAll(".phone")].map((c) => [c.dataset.id, c.getBoundingClientRect().top]));
      el.innerHTML = h;
      flip(el, tops);
      el.dataset.h = h;
    }
  }
  for (const el of view.querySelectorAll(".r")) el.dataset.h ||= regs.find((r) => r[0] === el.dataset.r)[1];
  prevScreen = screen;
  bind(view);
  if (screen === "pair") ensurePair();
}
// FLIP: remaining phone rows glide to their new place (transform only).
function flip(el, tops) {
  if (reduce.matches || !tops.size) return;
  for (const c of el.querySelectorAll(".phone")) {
    const dy = tops.has(c.dataset.id) ? tops.get(c.dataset.id) - c.getBoundingClientRect().top : 0;
    if (dy) c.animate([{ transform: `translateY(${dy}px)` }, { transform: "none" }], { duration: tok("--dur-med"), easing: getComputedStyle(document.documentElement).getPropertyValue("--ease-out") });
  }
}
// Hold ~600ms to confirm; release cancels. Pointer and Space/Enter.
function holdToConfirm(btn, onDone) {
  let t = null;
  const end = () => { clearTimeout(t); t = null; btn.classList.remove("holding"); };
  const start = () => { if (t) return; btn.classList.add("holding"); t = setTimeout(() => { end(); onDone(); }, tok("--dur-hold") || 600); };
  btn.addEventListener("pointerdown", start);
  for (const e of ["pointerup", "pointerleave", "pointercancel", "blur"]) btn.addEventListener(e, end);
  btn.addEventListener("keydown", (e) => { if (e.key === " " || e.key === "Enter") { e.preventDefault(); start(); } });
  btn.addEventListener("keyup", end);
  btn.addEventListener("contextmenu", (e) => { e.preventDefault(); end(); }); // touch long-press must not cancel the hold
}
function bind(view) {
  for (const b of view.querySelectorAll(".forget:not([data-b])")) {
    b.dataset.b = 1;
    holdToConfirm(b, () => {
      b.closest(".phone").classList.add("leave");
      const row = b.closest(".phone");
      setTimeout(() => invoke("forget_phone", { id: b.dataset.forget }).catch(() => row.classList.remove("leave")), reduce.matches ? 0 : 120); // failed: bring the row back
    });
  }
  const g = $("#guide");
  if (g && !g.dataset.b) { g.dataset.b = 1; g.onclick = () => { const c = g.cloneNode(true); g.replaceWith(c); c.onclick = g.onclick; }; }
  const a = $("#auto");
  if (a && !a.dataset.b) { a.dataset.b = 1; a.onchange = () => invoke("set_autostart", { on: a.checked }).catch(() => (a.checked = !a.checked)); }
}

// ---- pairing -------------------------------------------------------------
async function ensurePair() {
  if (!bt().ready || pair.view || pair.busy) return;
  pair.busy = true;
  try { pair.view = await invoke("start_pairing"); pair.st = "waiting"; pair.known = new Set(S.phones.map((p) => p.id)); armExpiry(); } catch (e) { pair.view = null; }
  pair.busy = false;
  render();
}
function armExpiry() {
  clearTimeout(pair.timer);
  pair.timer = setTimeout(() => { if (pair.st === "waiting") { pair.st = "expired"; render(); } }, PAIR_TTL_MS);
}
function closePair() { clearTimeout(pair.timer); pair.view = null; pair.st = "waiting"; }

// ---- events --------------------------------------------------------------
document.addEventListener("click", async (e) => {
  const t = e.target.closest("[data-go],[data-install],[data-later],[data-refresh],[data-newcode],[data-check],[data-copy],[data-logs]");
  if (!t) return;
  const d = t.dataset;
  if (d.copy !== undefined) { try { await navigator.clipboard.writeText(btLogText()); } catch {} return; }
  if (d.logs !== undefined) { invoke("open_log_folder").catch(() => {}); return; }
  if (d.go) {
    if (screen === "pair" && d.go !== "pair") closePair();
    if (d.go === "pair") { markSeen(); closePair(); }
    if (d.go === "settings") invoke("get_autostart").then((v) => { autostart = v; render(); }).catch(() => {});
    upToDate = false;
    screen = d.go;
  } else if (d.later !== undefined) upd = null;
  else if (d.install !== undefined) {
    upd.st = "busy"; render();
    try { await invoke("install_update"); } catch { upd.st = "fail"; }
  } else if (d.refresh !== undefined) S = await invoke("get_state");
  else if (d.newcode !== undefined) { closePair(); }
  else if (d.check !== undefined) {
    try { const v = await invoke("check_update_now"); if (v) upd = { v, st: "avail" }; else upToDate = true; } catch {}
  }
  render();
});
function onState(s) {
  S = s;
  if (screen === "pair" && pair.st === "waiting" && pair.known) {
    const np = s.phones.find((p) => !pair.known.has(p.id));
    if (np) { pair.st = "success"; pair.name = np.label; clearTimeout(pair.timer); }
  }
  if (s.phones.length) markSeen();
  render();
}
listen("state", (e) => onState(e.payload));
listen("update", (e) => { upd = { v: e.payload.version, st: "avail" }; render(); });
listen("open-pair", () => { markSeen(); closePair(); screen = "pair"; render(); });
setInterval(() => { if (S && screen === "home" && S.phones.some((p) => !p.connected)) render(); }, 60000); // refresh "x min ago"

(async () => {
  try { document.body.insertAdjacentHTML("afterbegin", await (await fetch("icons.svg")).text()); } catch {}
  autostart = await invoke("get_autostart").catch(() => false);
  onState(await invoke("get_state"));
})();
