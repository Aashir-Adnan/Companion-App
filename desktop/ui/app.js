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
let cc = { ask: null, msg: "" };               // Claude Code hooks: ask = "install" | "remove" while the confirm panel is open
let L = null, lerr = "";                      // launcher settings from Rust (launch_get) + last error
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
  return `<div class="card"><div class="hero"><button class="tile ${tint(s.c)}" data-pop="sd" aria-label="SoundDeck: ${s.t}">${ic("soundboard", "s32")}<span class="badge ${col(s.c)}">${ic(s.b)}</span></button><b>${s.t}</b></div>${guide}</div>`;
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


// ---- connection chain (derived from existing status; see knowledge/desktop.md) ----
const CHAIN = [["adapter", "bluetooth", "Bluetooth adapter"], ["listen", "wifi", "Listening"], ["phone", "phone", "Phone"], ["secure", "lock", "Secure link"], ["sd", "soundboard", "SoundDeck"]];
const ACT = { bts: ["settings", "Open Bluetooth settings"], log: ["l-folder", "Open log folder"], retry: ["refresh", "Retry"], pair: ["pair", "Show pairing code"], again: ["pair", "Pair again"], guide: ["settings", "Show me how"], details: ["bluetooth", "Details"] };
function chain() {
  const b = bt(), t = S.transports.find((x) => x.name === "bluetooth");
  const st = Object.fromEntries(CHAIN.map((c) => [c[0], "idle"]));
  if (b.st === "ready") { st.adapter = "ok"; st.listen = "ok"; }
  else if (b.st === "error") { st.adapter = "ok"; st.listen = "fail"; }
  else if (b.st === "wait") st.adapter = "pend";
  else st.adapter = "fail";
  if (st.listen === "ok") {
    if (S.phones.some((p) => p.connected)) { st.phone = "ok"; st.secure = "ok"; st.sd = S.sounddeck === "connected" ? "ok" : "fail"; }
    else if (t && t.secureFailed) { st.phone = "ok"; st.secure = "fail"; }
    else st.phone = "pend";
  }
  return st;
}
function failure(st) {
  const k = ["adapter", "listen", "secure", "sd"].find((k) => st[k] === "fail");
  if (!k) return null;
  const b = bt();
  const r = { adapter: { off: "Bluetooth is off", "no-adapter": "No Bluetooth adapter", unsupported: "Bluetooth not supported" }[b.st], listen: "Couldn’t start Bluetooth service", secure: "Phone code didn’t match", sd: S.sounddeck === "disabled" ? "External control is off" : "SoundDeck isn’t running" }[k];
  const a = { adapter: b.st === "off" ? ["bts"] : [], listen: ["log", "retry"], secure: ["again"], sd: S.sounddeck === "disabled" ? ["guide"] : [] }[k];
  return { k, r, a };
}
function popInfo(k) {
  if (k === "usb") return { t: "USB isn’t available yet. Use Bluetooth for now.", a: [] };
  if (k === "sd") { const d = S.sounddeck; return { t: d === "connected" ? "SoundDeck is connected. Pads on your phone will play." : d === "disabled" ? "SoundDeck is running, but External control is off. Turn it on in its settings." : "SoundDeck isn’t running. Start it on this PC.", a: d === "disabled" && screen !== "guide" ? ["guide"] : [] }; }
  const st = chain(), f = failure(st), s = st[k], b = bt();
  const T = {
    adapter: { ok: "Bluetooth is on. Phones can find this PC.", pend: "Starting Bluetooth…", fail: { off: "Bluetooth is switched off, so phones can’t find this PC. Turn it on.", "no-adapter": "This PC has no Bluetooth adapter, so phones can’t pair over Bluetooth.", unsupported: "Bluetooth isn’t supported on this system." }[b.st] },
    listen: { ok: "Kön is advertising its service, so your phone can connect.", fail: "Kön couldn’t start its Bluetooth service. The log has the details." },
    phone: { ok: "A phone is connected.", pend: "Waiting for a phone. Open Kön on it and scan the code." },
    secure: { ok: "The link is encrypted and the phone is verified.", fail: "The phone’s code didn’t match this PC. Pair it again." },
    sd: { ok: "SoundDeck is connected. Pads will play.", fail: S.sounddeck === "disabled" ? "External control is off in SoundDeck." : "SoundDeck isn’t running. Start it on this PC." },
  }[k];
  let a = s === "fail" && f && f.k === k ? [...f.a] : [];
  if (k === "phone" && s === "pend" && screen !== "pair" && screen !== "guide") a = ["pair"];
  if ((k === "adapter" || k === "listen") && s !== "idle" && screen !== "bt") a.push("details");
  return { t: T[s] || "Waiting for the earlier steps.", a };
}
const chainCard = () => {
  const st = chain(), f = failure(st);
  let h = '<div class="chain" role="list" aria-label="Connection steps">';
  CHAIN.forEach(([k, i, l], n) => {
    if (n) h += `<i class="cw ${st[k] === "ok" ? "ok" : ""}"></i>`;
    h += `<button class="cn ${st[k]}" role="listitem" data-pop="${k}" aria-label="${l}: ${({ ok: "ok", fail: "failed", pend: "waiting", idle: "not started" })[st[k]]}">${ic(i)}${st[k] === "ok" ? `<span class="badge st-ok">${ic("check")}</span>` : st[k] === "fail" ? `<span class="badge st-err">${ic("warning")}</span>` : ""}</button>`;
  });
  h += "</div>";
  if (f) h += `<div class="failline">${ic("warning", "s20 st-err")}<span>${esc(f.r)}</span>${f.a[0] ? `<button class="ibtn acc sm" data-act="${f.a[0]}" aria-label="${ACT[f.a[0]][1]}" title="${ACT[f.a[0]][1]}">${ic(ACT[f.a[0]][0], "s20")}</button>` : ""}</div>`;
  return h;
};
// ---- popover: Floating UI positions it; click pins, hover/focus peek, Esc/outside closes ----
let popKey = null, pinned = false, hoverT = 0;
function openPop(key, pin) {
  const ref = document.querySelector(`[data-pop="${key}"]`), el = $("#pop");
  if (!ref || !S) return closePop();
  document.querySelectorAll("[data-pop][aria-describedby]").forEach((r) => { r.removeAttribute("aria-describedby"); r.removeAttribute("aria-expanded"); });
  popKey = key; pinned = pinned || !!pin;
  const i = popInfo(key);
  const html = `<p>${esc(i.t)}</p>${i.a.length ? `<div class="acts">${i.a.map((x, n) => `<button class="pact ${n ? "" : "acc"}" data-act="${x}">${ic(ACT[x][0])}${ACT[x][1]}</button>`).join("")}</div>` : ""}`;
  if (el.innerHTML !== html) el.innerHTML = html;
  const was = el.hidden;
  el.hidden = false;
  ref.setAttribute("aria-describedby", "pop"); ref.setAttribute("aria-expanded", "true");
  const F = FloatingUIDOM;
  F.computePosition(ref, el, { placement: ref.classList.contains("cn") ? "top" : "bottom", middleware: [F.offset(10), F.flip(), F.shift({ padding: 12 })] }).then(({ x, y }) => { el.style.left = Math.max(12, Math.min(x, document.body.clientWidth - el.offsetWidth - 12)) + "px"; el.style.top = y + "px"; });
  if (!was) el.style.animation = "";
}
function closePop() {
  popKey = null; pinned = false; clearTimeout(hoverT); $("#pop").hidden = true;
  document.querySelectorAll("[data-pop][aria-describedby]").forEach((r) => { r.removeAttribute("aria-describedby"); r.removeAttribute("aria-expanded"); });
}
document.addEventListener("mouseover", (e) => { const r = e.target.closest("[data-pop]"); if (r && !pinned) { clearTimeout(hoverT); hoverT = setTimeout(() => openPop(r.dataset.pop), 250); } });
document.addEventListener("mouseout", (e) => { const r = e.target.closest("[data-pop]"); if (r && !pinned && !(e.relatedTarget && e.relatedTarget.closest && e.relatedTarget.closest("#pop"))) { clearTimeout(hoverT); closePop(); } });
$("#pop").addEventListener("mouseleave", () => { if (!pinned) closePop(); });
document.addEventListener("focusin", (e) => { const r = e.target.closest && e.target.closest("[data-pop]"); if (r && !pinned) openPop(r.dataset.pop); });
document.addEventListener("focusout", (e) => { if (!pinned && !(e.relatedTarget && e.relatedTarget.closest && (e.relatedTarget.closest("#pop") || e.relatedTarget.closest("[data-pop]")))) closePop(); });
document.addEventListener("keydown", (e) => { if (e.key === "Escape" && popKey) { const r = document.querySelector(`[data-pop="${popKey}"]`); closePop(); r && r.focus(); } });
document.addEventListener("pointerdown", (e) => { if (popKey && !e.target.closest("#pop,[data-pop]")) closePop(); });

// ---- first-run guide: 1 app, 2 SoundDeck, 3 pair, 4 try a pad ----
let guide = { step: 1, pressBase: 0 };
const guideDone = (i) => i < guide.step || (i === guide.step && [0, false, S.sounddeck === "connected", pair.st === "success", S.presses > guide.pressBase][i]);
let apkQr = ""; // svg of the releases-page QR (Rust: app_qr), fetched on first guide open

// ---- screens: arrays of [regionKey, html] (fixed keys per screen so regions patch independently) ----
const SCREENS = {
  welcome: () => [
    ["main", `<div class="center welcome"><img src="kon-mark.svg" width="112" height="112" alt="Kön"><div class="nodes"><div class="node" style="--n:0">${ic("soundboard")}${S.sounddeck === "connected" ? `<span class="badge st-ok">${ic("check")}</span>` : ""}</div><div class="wire" style="--n:0"></div><div class="node" style="--n:1">${ic("desktop")}</div><div class="wire" style="--n:1"></div><div class="node" style="--n:2">${ic("phone")}</div></div></div>`],
    ["dock", `<div class="dock" style="flex-direction:column;align-items:center;gap:8px"><button class="ibtn acc fab" data-go="guide" aria-label="Start guide">${ic("play", "s32")}</button><button class="skip" data-go="home">Skip</button></div>`],
  ],
  home: () => {
    const b = bt();
    return [
      ["bar", bar(`<img class="logo" src="${MARK_SMALL}" alt="Kön">`, `<button class="ibtn" data-pop="usb" style="opacity:.5" aria-label="USB: coming soon">${ic("usb")}</button><button class="ibtn" data-go="settings" aria-label="Settings">${ic("settings")}</button>`)],
      ["banner", banner()],
      ["scroll", `<div class="scroll">${sdTile()}${chainCard()}${S.phones.length ? `<div class="phones">${phoneRows()}</div>` : `<div class="empty"><button class="ghost" data-go="pair" aria-label="Pair phone">${ic("phone", "s32")}</button></div>`}</div>`],
      ["dock", `<div class="dock"><button class="ibtn acc fab" data-go="pair" aria-label="Pair phone">${ic("pair", "s32")}${b.ready ? "" : `<span class="badge ${col(b.c)}">${ic("warning")}</span>`}</button></div>`],
    ];
  },
  pair: () => {
    const b = bt();
    const top = bar(`<button class="ibtn" data-go="home" aria-label="Close">${ic("l-x")}</button>`, `<button class="link" style="min-height:0;padding:4px 10px;border-radius:99px;gap:8px" data-pop="adapter" aria-label="Bluetooth"><span class="${col(b.c)}" style="position:relative">${ic("bluetooth", "s20")}<i class="dot ${b.c === "ok" ? "" : b.c}" style="width:8px;height:8px;right:-4px;top:-3px"></i></span></button>`);
    let body;
    if (!b.ready) body = `<div class="center">${btVis(1)}<div class="t">${b.t}</div>${btDetail()}${b.st === "error" || b.st === "off" ? retry("Check again") : ""}</div>`;
    else if (pair.st === "success") body = `<div class="center"><div class="big-ok draw"><svg viewBox="0 0 24 24"><path pathLength="1" d="M5 12.5l4.5 4.5L19 7.5"/></svg></div><div class="t arrive" style="animation-delay:calc(var(--dur-med)*2)">${esc(pair.name)}</div><button class="ibtn acc" data-go="home" aria-label="Done">${ic("check")}</button></div>`;
    else {
      const exp = pair.st === "expired";
      body = `<div class="center" style="gap:0"><div class="qrwrap"><div class="${exp ? "" : "breath"}" style="border-radius:var(--radius-lg)"><div class="qr ${exp ? "stale" : ""}">${pair.view ? pair.view.svg : ""}${exp ? `<button class="ibtn acc" data-newcode aria-label="New code">${ic("refresh", "s32")}</button>` : ""}</div></div></div><div class="expiry" ${exp ? 'style="opacity:.4"' : ""}>${exp ? "" : `<i style="animation-duration:${PAIR_TTL_MS}ms"></i>`}</div></div><div style="padding-bottom:var(--space-sm)">${chainCard()}</div>`;
    }
    return [["bar", top], ["body", body]];
  },
  guide: () => {
    const g = guide.step;
    const steps = '<ol class="steps" aria-label="Setup steps">' + [1, 2, 3, 4].map((i) => (i > 1 ? `<li class="cw ${guideDone(i - 1) ? "ok" : ""}" role="presentation"></li>` : "") + `<li class="${guideDone(i) ? "done" : ""}" ${i === g ? 'aria-current="step"' : ""} aria-label="Step ${i}${guideDone(i) ? " done" : ""}">${guideDone(i) ? '<svg viewBox="0 0 24 24" class="draw"><path pathLength="1" d="M5 12.5l4.5 4.5L19 7.5"/></svg>' : i}</li>`).join("") + "</ol>";
    const hit = S.presses > guide.pressBase;
    const body = [0,
      `<div class="gqr">${apkQr}</div><div class="xfer">${ic("download")}${ic("phone")}</div><div class="line">Get Kön on your phone</div>`,
      `<div style="width:100%">${sdTile()}</div><div class="line">${S.sounddeck === "connected" ? "SoundDeck is connected" : "Turn on External control"}</div>`,
      pair.st === "success" ? `<div class="big-ok draw"><svg viewBox="0 0 24 24"><path pathLength="1" d="M5 12.5l4.5 4.5L19 7.5"/></svg></div><div class="line">${esc(pair.name)}</div>`
        : !bt().ready ? `${btVis(1)}<div class="line">${bt().t}</div>${btDetail()}`
        : `<div class="${pair.st === "expired" ? "" : "breath"}" style="border-radius:var(--radius-lg)"><div class="qr ${pair.st === "expired" ? "stale" : ""}" style="width:196px;height:196px">${pair.view ? pair.view.svg : ""}${pair.st === "expired" ? `<button class="ibtn acc" data-newcode aria-label="New code">${ic("refresh", "s32")}</button>` : ""}</div></div><div class="xfer">${pair.st === "expired" ? "" : '<span class="dots"><i></i><i></i><i></i></span>'}</div><div class="line">Scan with Kön</div>`,
      `<div style="position:relative"><div class="pads ${hit ? "hit" : ""}">${"<i></i>".repeat(9)}</div>${hit ? `<span class="badge st-ok draw" style="width:40px;height:40px;right:-14px;bottom:-14px;background:var(--c-bg);box-shadow:0 0 0 3px var(--c-bg)"><svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path pathLength="1" d="M5 12.5l4.5 4.5L19 7.5"/></svg></span>` : ""}</div><div class="line">${hit ? "It works" : "Tap a pad on your phone"}</div>`][g];
    const ok = g === 1 || guideDone(g), dis = ok ? "" : 'disabled style="opacity:.35;pointer-events:none"';
    return [
      ["bar", bar(g > 1 ? `<button class="ibtn" data-gprev aria-label="Back">${ic("l-back")}</button>` : '<span class="ibtn"></span>', `<button class="skip" data-go="home">Skip</button>`)],
      ["steps", steps],
      ["body", `<div class="gbody">${body}</div>`],
      ["dock", `<div class="dock">${g < 4 ? `<button class="ibtn acc fab" data-gnext aria-label="Next" ${dis}>${ic("l-next", "s32")}</button>` : `<button class="ibtn acc fab" data-go="home" aria-label="Finish" ${dis}>${ic("check", "s32")}</button>`}</div>`],
    ];
  },
  bt: () => {
    const b = bt();
    return [["bar", bar(back)], ["body", `<div class="center">${btVis(1)}<div class="t">${b.t}</div>${btDetail()}${b.st === "error" || b.st === "off" ? retry("Check again") : ""}${b.st === "off" ? '<span class="dots shim"><i></i><i></i><i></i></span>' : ""}${btLog()}</div>`]];
  },
  launch: () => {
    const c = L && L.config, pre = c && c.presets[0];
    const rows = !c ? "" : [
      `<div class="row"><b>Browser</b><select data-lbrowser aria-label="Browser"><option value="">System default</option>${L.browsers.map((b) => `<option value="${esc(b.id)}" ${c.browser === b.id ? "selected" : ""}>${esc(b.name)}</option>`).join("")}</select></div>`,
      `<div class="row"><b>Spotify Jam link</b><input data-ljam value="${esc(c.jamUrl || "")}" placeholder="https://open.spotify.com/…" aria-label="Spotify Jam invite link"><button class="ibtn sm" data-ljamsave aria-label="Save Jam link">${ic("check", "s20")}</button></div>`,
      `<div class="dim d" style="font-size:12px;padding:0 var(--space-xs)">Paste a Jam invite link here and it joins that Jam. Spotify does not let apps create, name or stop a Jam.</div>`,
      ...c.launchers.concat(c.jamUrl ? [{ id: "jam", name: "Spotify Jam", target: { kind: "uri" } }] : []).map((l) => `<div class="row"><b>${esc(l.name)}</b><label class="toggle" title="In “${esc(pre.name)}”"><input type="checkbox" data-lpre="${esc(l.id)}" ${pre.launchers.includes(l.id) ? "checked" : ""}><i></i></label>${l.target.kind === "exe" ? `<button class="ibtn sm" data-ldel="${esc(l.id)}" aria-label="Remove ${esc(l.name)}">${ic("l-x", "s20")}</button>` : ""}</div>`),
      `<div class="row"><input data-lname placeholder="Name" aria-label="Program name" style="flex:1"><input data-lpath placeholder="C:\\Path\\program.exe" aria-label="Program path" style="flex:2"><button class="ibtn sm" data-ladd aria-label="Add program">${ic("check", "s20")}</button></div>`,
    ].join("");
    return [["bar", bar(`<button class="ibtn" data-go="settings" aria-label="Back">${ic("l-back")}</button>`)], ["rows", `<div class="scroll">${rows}${lerr ? `<div class="codechip mono">${esc(lerr)}</div>` : ""}</div>`]];
  },
  settings: () => [
    ["bar", bar(back)],
    ["rows", `<div class="row">${ic("power")}<b>Start on login</b><label class="toggle"><input type="checkbox" id="auto" ${autostart ? "checked" : ""}><i></i></label></div><button class="row tap" data-go="launch" style="width:100%;text-align:left">${ic("play")}<b>Launcher</b>${ic("l-next", "dim")}</button><button class="row tap" data-go="guide" style="width:100%;text-align:left">${ic("play")}<b>Guide</b>${ic("l-next", "dim")}</button><div class="row">${ic("refresh")}<b>v${esc(S.version)}${S.mock ? " · mock" : ""}</b>${upToDate ? `<span class="st-ok draw">${ic("check")}</span>` : ""}<button class="ibtn sm" data-check aria-label="Check for updates">${ic("download", "s20")}</button></div>${ccRow()}`],
  ],
};

// Claude Code hooks row (Settings). Nothing is written until the user presses the confirm button in the panel.
const CC = { "not-installed": "Not connected", installed: "Connected", outdated: "Needs reinstall" };
function ccRow() {
  const c = S.claude;
  if (!c.listening) return `<div class="row">${ic("warning")}<b>Claude Code</b><span class="dim">Unavailable</span></div>`;
  if (cc.ask) {
    const rm = cc.ask === "remove";
    return `<div class="cc" role="group" aria-label="Claude Code hooks"><b>${rm ? "Remove Kön from Claude Code?" : "Let Kön watch Claude Code?"}</b><p>${rm ? "Kön removes only its own entries from" : "Kön adds small status hooks to"} <code>${esc(c.settingsPath)}</code>${rm ? "." : ". A backup is saved next to it first. Only the project folder name, state and tool name are used; prompts and file contents are never stored or sent."}</p><div class="acts"><button class="skip" data-cc="cancel">Cancel</button><button class="skip on" data-cc="${rm ? "remove" : "install"}">${rm ? "Remove" : "Install"}</button></div></div>`;
  }
  const on = c.hooks !== "not-installed";
  return `<div class="row">${ic("play")}<b>Claude Code</b><span class="dim">${cc.msg || CC[c.hooks]}${c.sessions ? ` · ${c.sessions} running` : ""}</span><button class="skip" data-cc="${on && c.hooks === "installed" ? "ask-remove" : "ask-install"}">${c.hooks === "installed" ? "Remove" : c.hooks === "outdated" ? "Reinstall" : "Install"}</button></div>`;
}
async function ccAct(a) {
  if (a === "ask-install" || a === "ask-remove") { cc = { ask: a.slice(4), msg: "" }; return render(); }
  const was = cc.ask; cc.ask = null;
  if (a === "install" || a === "remove") {
    cc.msg = await invoke(a === "install" ? "claude_install" : "claude_uninstall", { confirmed: true }).then(() => (a === "install" ? "Connected" : "Removed")).catch((e) => String(e));
    setTimeout(() => { cc.msg = ""; render(); }, 4000);
  }
  render();
}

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
  if (screen === "pair" || (screen === "guide" && guide.step === 3)) ensurePair();
  if (popKey) openPop(popKey);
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
  for (const b of view.querySelectorAll("[data-cc]:not([data-b])")) { b.dataset.b = 1; b.onclick = () => ccAct(b.dataset.cc); }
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

function startGuide(step) { guide = { step, pressBase: S.presses }; closePair(); screen = "guide"; enterStep(); }
function enterStep() {
  if (guide.step === 1 && !apkQr) invoke("app_qr").then((v) => { apkQr = v; render(); }).catch(() => {});
  if (guide.step === 3) { closePair(); ensurePair(); }
  if (guide.step === 4) guide.pressBase = S.presses;
}
// ---- launcher settings (what the phone's one-tap page may open; the phone sends ids only) ----
const lload = () => invoke("launch_get").then((v) => { L = v; render(); }).catch(() => {});
const lcall = (cmd, args) => invoke(cmd, args).then(() => { lerr = ""; return lload(); }).catch((e) => { lerr = String(e); lload(); });
document.addEventListener("change", (e) => {
  const t = e.target;
  if (t.matches("[data-lbrowser]")) lcall("launch_set_browser", { id: t.value || null });
  else if (t.matches("[data-lpre]")) lcall("launch_set_in_preset", { preset: L.config.presets[0].id, launcher: t.dataset.lpre, on: t.checked });
});
document.addEventListener("click", (e) => {
  const t = e.target.closest("[data-ljamsave],[data-ladd],[data-ldel]");
  if (!t) return;
  if (t.matches("[data-ljamsave]")) lcall("launch_set_jam", { url: $("[data-ljam]").value || null });
  else if (t.matches("[data-ladd]")) lcall("launch_add_exe", { name: $("[data-lname]").value, path: $("[data-lpath]").value });
  else lcall("launch_remove", { id: t.dataset.ldel });
});
// ---- events --------------------------------------------------------------
document.addEventListener("click", async (e) => {
  const pp = e.target.closest("[data-pop]");
  if (pp && !e.target.closest("#pop")) { pinned = false; if (popKey === pp.dataset.pop && !$("#pop").hidden) closePop(); else openPop(pp.dataset.pop, true); return; }
  const t = e.target.closest("[data-go],[data-install],[data-later],[data-refresh],[data-newcode],[data-check],[data-copy],[data-logs],[data-act],[data-gnext],[data-gprev]");
  if (!t) return;
  const d = t.dataset;
  if (d.act !== undefined) {
    const a = d.act; closePop();
    if (a === "bts") invoke("open_bt_settings").catch(() => {});
    else if (a === "log") invoke("open_log_folder").catch(() => {});
    else if (a === "retry") S = await invoke("get_state");
    else if (a === "pair" || a === "again") { markSeen(); closePair(); screen = "pair"; }
    else if (a === "guide") startGuide(2);
    else if (a === "details") screen = "bt";
    render(); return;
  }
  if (d.gnext !== undefined) { guide.step = Math.min(4, guide.step + 1); enterStep(); render(); return; }
  if (d.gprev !== undefined) { guide.step = Math.max(1, guide.step - 1); enterStep(); render(); return; }
  if (d.copy !== undefined) { try { await navigator.clipboard.writeText(btLogText()); } catch {} return; }
  if (d.logs !== undefined) { invoke("open_log_folder").catch(() => {}); return; }
  if (d.go) {
    if (screen === "pair" && d.go !== "pair") closePair();
    if (d.go === "pair") { markSeen(); closePair(); }
    if (d.go === "guide") { markSeen(); startGuide(1); return render(); }
    if (screen === "guide" && d.go !== "guide") closePair();
    closePop();
    if (d.go === "launch") lload();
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
  if ((screen === "pair" || (screen === "guide" && guide.step === 3)) && pair.st === "waiting" && pair.known) {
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
