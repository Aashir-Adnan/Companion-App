const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const $ = (s) => document.querySelector(s);
// Greek kit icons (local sprite in index.html) stand in for the shared sprite's generic ones.
const GREEK = { soundboard: "l-amphora", settings: "l-stoa" };
const ic = (n, c = "") => { n = GREEK[n] || n; return `<svg class="i ${c}" aria-hidden="true"><use href="#${n.startsWith("l-") ? n : "i-" + n}"/></svg>`; };
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" })[c]);
const reduce = matchMedia("(prefers-reduced-motion: reduce)");
const PAIR_TTL_MS = 120000; // a QR is shown for 2 min, then asks for a fresh one
const tok = (n) => parseFloat(getComputedStyle(document.documentElement).getPropertyValue(n)) || 0; // motion tokens live in tokens.css
// Kön mark (same strokes as design/logo/mark.svg) cast in bronze on a marble medallion.
const MARK = (cls) => `<svg class="${cls}" viewBox="0 0 512 512" role="img" aria-label="${T.app}"><circle cx="256" cy="256" r="240" class="mk-coin"/><circle cx="256" cy="256" r="212" class="mk-rim"/><path d="M175 150V362M310 150L185 268M235 228L318 362" class="mk-k"/><circle cx="372" cy="170" r="24" class="mk-dot"/></svg>`;

// ---- model -------------------------------------------------------------
let S = null;                                  // UiState from Rust
let screen = "home", prevScreen = null;        // welcome | home | pair | bt | settings | launch
let pair = { st: "waiting", view: null, known: null, name: "", timer: 0 }; // st: waiting | success | expired
let upd = null;                                // { v, st: avail | busy | fail }
let autostart = false, upToDate = false;
let cc = { ask: null, msg: "" };               // Claude Code hooks: ask = "install" | "remove" while the confirm panel is open
let L = null, lerr = "";                      // launcher settings from Rust (launch_get) + last error
const seen = () => { try { return localStorage.getItem("kon_seen") === "1"; } catch { return true; } };
const markSeen = () => { try { localStorage.setItem("kon_seen", "1"); } catch {} };

// Bluetooth/SoundDeck presentation. c = colour class, b = badge icon.
const BT = {
  ready: { c: "ok", b: "check", t: T.bt.ready },
  off: { c: "warn", b: "power", t: T.bt.off, d: T.bt.offHint, slash: 1 },
  "no-adapter": { c: "dim", b: "warning", t: T.bt.noAdapter, slash: 1 },
  unsupported: { c: "dim", b: "warning", t: T.bt.unsupported },
  error: { c: "err", b: "warning", t: T.bt.error },
  wait: { c: "dim", b: "refresh", t: T.bt.wait },
};
const SD = {
  connected: { c: "ok", b: "check", t: T.sd.connected },
  disabled: { c: "warn", b: "power", t: T.sd.disabled },
  "not-running": { c: "dim", b: "close", t: T.sd.notRunning },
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
  return `<div class="tile ${big ? "lg" : ""} ${tint(b.c)} ${col(b.c)}">${ic("bluetooth", big ? "s48" : "")}${b.slash ? '<i class="slash"></i>' : ""}<span class="badge ${col(b.c)}">${ic(b.b)}</span></div>`;
};
const bar = (l, r = "") => `<div class="bar">${l}<span class="bar-r">${r}</span></div>`;
const back = `<button class="ibtn" data-go="home" aria-label="${T.nav.back}">${ic("l-back")}</button>`;
const title = (t) => `<h1 class="carve">${esc(t)}</h1>`;
const btn = (attrs, icon, label, cls = "") => `<button class="btn ${cls}" ${attrs}>${icon ? ic(icon, "s20") : ""}<span>${esc(label)}</span></button>`;
const btDetail = () => { const b = bt(); return b.d ? `<div class="${b.st === "error" ? "codechip mono" : b.st === "ready" ? "dim mono" : "dim d"}">${esc(b.d)}</div>` : ""; };
// Diagnostics for the Bluetooth screen: newest lines, selectable, with copy + open-log-folder buttons.
const btLogText = () => { const t = S && S.transports.find((x) => x.name === "bluetooth"); return t ? [...(t.lastError ? [T.bt.lastError(t.lastError)] : []), ...t.events.slice(-15)].join("\n") : ""; };
const btLog = () => {
  const txt = btLogText();
  return `<div class="btlog"><pre class="mono" tabindex="0" aria-label="${T.bt.log}">${esc(txt || T.bt.logEmpty)}</pre><div class="acts-r"><button class="ibtn sm" data-copy aria-label="${T.bt.copy}" title="${T.bt.copy}">${ic("l-copy", "s20")}</button><button class="ibtn sm" data-logs aria-label="${T.bt.openLogs}" title="${T.bt.openLogs}">${ic("l-folder", "s20")}</button></div></div>`;
};
const retry = (label) => btn("data-refresh", "refresh", label);

function sdTile() {
  const k = S.sounddeck, s = sd();
  const guide = k === "disabled"
    ? `<div class="guide" id="guide" title="${T.sd.replay}"><div class="node" style="--n:0">${ic("soundboard")}</div><div class="wire" style="--n:0"></div><div class="node" style="--n:1">${ic("settings")}</div><div class="wire" style="--n:1"></div><div class="node" style="--n:2"><div class="sw"></div></div></div><div class="hint">${ic("settings", "s20")} ${T.sd.path}</div>`
    : k === "connected" ? ""
    : `<div class="guide"><div class="node">${ic("desktop")}</div><div class="wire"></div><div class="node shim">${ic("soundboard")}</div></div>`;
  return `<div class="card"><div class="hero"><button class="tile ${tint(s.c)}" data-pop="sd" aria-label="${T.sd.aria(s.t)}">${ic("soundboard", "s32")}<span class="badge ${col(s.c)}">${ic(s.b)}</span></button><div class="hero-t"><small class="carve-sm">${T.sd.name}</small><b>${s.t}</b></div></div>${guide}</div>`;
}
// Update banner = tabula ansata: the bronze tablet itself carries the text.
function banner() {
  if (!upd) return "";
  if (upd.st === "avail") return `<div class="tablet arrive"><b>${esc(T.upd.ready(upd.v))}</b><button class="btn sm cream" data-install>${T.upd.install}</button><button class="ibtn sm on-bronze" data-later aria-label="${T.upd.later}">${ic("l-x", "s20")}</button></div>`;
  if (upd.st === "busy") return `<div class="tablet"><b>${esc(T.upd.installing(upd.v))}</b><i class="prog"></i></div>`;
  return `<div class="tablet err arrive"><b>${T.upd.failed}</b><button class="btn sm cream" data-install>${T.upd.retry}</button><button class="ibtn sm on-bronze" data-later aria-label="${T.upd.dismiss}">${ic("l-x", "s20")}</button></div>`;
}
const ago = (ms) => {
  if (!ms) return T.ago.never;
  const m = Math.round((Date.now() - ms) / 60000);
  return m < 1 ? T.ago.now : m < 60 ? T.ago.min(m) : m < 1440 ? T.ago.h(Math.round(m / 60)) : T.ago.d(Math.round(m / 1440));
};
const VIA = { wifi: "wifi", bluetooth: "bluetooth" };
const phoneRows = () => S.phones.map((p) => `<div class="phone" data-id="${esc(p.id)}"><div class="tile sm">${ic("phone")}${p.connected ? '<i class="dot"></i>' : ""}${p.connected && VIA[p.via] ? `<span class="badge" title="${T.links.via[p.via]}" aria-label="${T.links.via[p.via]}">${ic(VIA[p.via])}</span>` : ""}</div><div class="nm">${esc(p.label)}${p.connected ? "" : `<small>${ago(p.lastSeenMs)}</small>`}</div><button class="ibtn sm forget" data-forget="${esc(p.id)}" aria-label="${T.home.forget}" title="${T.home.forget}">${ic("trash", "s20")}</button></div>`).join("");


// ---- connection chain (derived from existing status; see knowledge/desktop.md) ----
const CHAIN = [["adapter", "bluetooth"], ["listen", "l-stoa"], ["phone", "phone"], ["secure", "lock"], ["sd", "soundboard"]];
// Wi-Fi transport view. Ready detail is "ip:port, ..." and may end "(not advertised: …)".
const wifi = () => {
  const t = S && S.transports.find((x) => x.name === "wifi");
  const st = t ? t.state : "wait";
  const adv = st === "ready" && !/not advertised/.test(t.detail);
  const W = T.wifi;
  const v = { ready: adv ? [W.ready, "ok"] : [W.noAdvert, "warn"], off: [W.off, "dim"], "no-adapter": [W.noNet, "warn"], error: [W.error, "err"], wait: [W.wait, "dim"] }[st] || [W.error, "err"];
  const d = st === "ready" ? W.detail(S.pcName, t.detail.split(" (")[0]) : st === "off" ? W.offHint : st === "no-adapter" ? W.noNetHint : t ? t.detail : "";
  return { st, t: v[0], c: v[1], d, ready: st === "ready", present: !!t };
};
const FW_ACT = { "no-rule": "firewall", blocked: "firewall", "public-network": "netsettings" };
const ACT = { firewall: "lock", netsettings: "settings", bts: "settings", log: "l-folder", retry: "refresh", pair: "pair", again: "pair", guide: "settings", details: "bluetooth" };
function chain() {
  const b = bt(), t = S.transports.find((x) => x.name === "bluetooth");
  const st = Object.fromEntries(CHAIN.map((c) => [c[0], "idle"]));
  if (b.st === "ready" || wifi().ready) { st.adapter = "ok"; st.listen = "ok"; } // either link lets a phone in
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
  const b = bt(), F = T.chain.fail;
  const r = { adapter: F[b.st], listen: F.listen, secure: F.secure, sd: S.sounddeck === "disabled" ? F.sdOff : F.sdDown }[k];
  const a = { adapter: b.st === "off" ? ["bts"] : [], listen: ["log", "retry"], secure: ["again"], sd: S.sounddeck === "disabled" ? ["guide"] : [] }[k];
  return { k, r, a };
}
function popInfo(k) {
  const P = T.pop;
  if (k === "usb") return { t: P.usb, a: [] };
  if (k === "sd") { const d = S.sounddeck; return { t: d === "connected" ? P.sdOk : d === "disabled" ? P.sdOff : P.sdDown, a: d === "disabled" && screen !== "guide" ? ["guide"] : [] }; }
  const st = chain(), f = failure(st), s = st[k], b = bt();
  const M = { ...P[k] };
  if (k === "adapter") { M.fail = P.adapter[b.st]; if (!b.ready && wifi().ready) M.ok = P.adapter.wifi; }
  if (k === "sd") M.fail = S.sounddeck === "disabled" ? P.sd.off : P.sd.down;
  let a = s === "fail" && f && f.k === k ? [...f.a] : [];
  if (k === "phone" && s === "pend" && screen !== "pair" && screen !== "guide") a = ["pair"];
  if ((k === "adapter" || k === "listen") && s !== "idle" && screen !== "bt") a.push("details");
  return { t: M[s] || P.waiting, a };
}
const chainCard = () => {
  const st = chain(), f = failure(st);
  let h = `<div class="chain" role="list" aria-label="${T.chain.aria}">`;
  const onWifi = !bt().ready && wifi().ready; // first step shows the link that actually lets phones in
  CHAIN.forEach(([k, i], n) => {
    if (n) h += `<i class="cw ${st[k] === "ok" ? "ok" : ""}"></i>`;
    if (k === "adapter" && onWifi) i = "wifi";
    h += `<button class="cn ${st[k]}" role="listitem" data-pop="${k}" aria-label="${T.chain.steps[k === "adapter" && onWifi ? "wifi" : k]}: ${T.chain.state[st[k]]}">${ic(i)}${st[k] === "ok" ? `<span class="badge st-ok">${ic("check")}</span>` : st[k] === "fail" ? `<span class="badge st-err">${ic("warning")}</span>` : ""}</button>`;
  });
  h += "</div>";
  if (f) h += `<div class="failline">${ic("warning", "s20 st-err")}<span>${esc(f.r)}</span>${f.a[0] ? btn(`data-act="${f.a[0]}"`, ACT[f.a[0]], T.act[f.a[0]], "sm") : ""}</div>`;
  return h;
};
// Links: one row per transport (state word + detail), then a firewall notice with its fix when Windows blocks Wi-Fi.
const linkRows = () => {
  const b = bt(), w = wifi();
  if (!w.present) return ""; // companion without the Wi-Fi transport
  const row = (icon, name, word, c, d, mono) => `<div class="row">${ic(icon)}<b>${name}${d ? `<small class="dim ${mono ? "mono" : ""}">${esc(d)}</small>` : ""}</b><span class="${col(c)}">${esc(word)}</span></div>`;
  let h = `<div class="rows" aria-label="${T.links.aria}">${row(b.ready ? "bluetooth" : "bluetooth-off", T.links.bt, T.links.btState[b.st] || T.links.btState.error, b.c, b.ready ? b.d : "", true)}${row(w.ready ? "wifi" : "wifi-off", T.links.wifi, w.t, w.c, w.d, w.ready)}</div>`;
  const fa = w.ready && FW_ACT[S.firewall];
  if (fa) h += `<div class="failline" title="${esc(T.firewall.long[S.firewall])}">${ic("warning", "s20 st-err")}<span>${esc(fwMsg || T.firewall[S.firewall])}</span>${btn(`data-act="${fa}" aria-label="${esc(T.firewall.long[S.firewall])}"`, ACT[fa], T.act[fa], "sm")}</div>`;
  return h;
};
let fwMsg = "";
// ---- popover: Floating UI positions it; click pins, hover/focus peek, Esc/outside closes ----
let popKey = null, pinned = false, hoverT = 0;
function openPop(key, pin) {
  const ref = document.querySelector(`[data-pop="${key}"]`), el = $("#pop");
  if (!ref || !S) return closePop();
  document.querySelectorAll("[data-pop][aria-describedby]").forEach((r) => { r.removeAttribute("aria-describedby"); r.removeAttribute("aria-expanded"); });
  popKey = key; pinned = pinned || !!pin;
  const i = popInfo(key);
  const html = `<p>${esc(i.t)}</p>${i.a.length ? `<div class="acts">${i.a.map((x, n) => `<button class="pact ${n ? "" : "acc"}" data-act="${x}">${ic(ACT[x])}${T.act[x]}</button>`).join("")}</div>` : ""}`;
  if (el.innerHTML !== html) el.innerHTML = html;
  const was = el.hidden;
  el.hidden = false;
  ref.setAttribute("aria-describedby", "pop"); ref.setAttribute("aria-expanded", "true");
  const F = FloatingUIDOM;
  F.computePosition(ref, el, { placement: ref.classList.contains("cn") ? "top" : "bottom", middleware: [F.offset(10), F.flip(), F.shift({ padding: 12 })] }).then(({ x, y, placement }) => { el.style.left = Math.max(12, Math.min(x, document.body.clientWidth - el.offsetWidth - 12)) + "px"; el.style.top = y + "px"; el.dataset.side = placement.split("-")[0]; el.style.setProperty("--ax", Math.max(16, Math.min(el.offsetWidth - 16, ref.getBoundingClientRect().left + ref.offsetWidth / 2 - parseFloat(el.style.left))) + "px"); });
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
const CHECK = (cls = "") => `<svg viewBox="0 0 24 24" class="draw ${cls}" aria-hidden="true"><path pathLength="1" d="M5 12.5l4.5 4.5L19 7.5"/></svg>`;
const qr = (svg, exp, cls = "") => `<div class="${exp ? "" : "breath"} qrframe"><div class="qr ${cls} ${exp ? "stale" : ""}">${svg || ""}${exp ? `<button class="btn" data-newcode>${ic("refresh", "s20")}<span>${T.pair.newCode}</span></button>` : ""}</div></div>`;

// ---- screens: arrays of [regionKey, html] (fixed keys per screen so regions patch independently) ----
const SCREENS = {
  welcome: () => [
    ["main", `<div class="center welcome">${MARK("mark")}<h1 class="carve">${T.welcome.title}</h1><div class="nodes"><div class="node" style="--n:0">${ic("soundboard")}${S.sounddeck === "connected" ? `<span class="badge st-ok">${ic("check")}</span>` : ""}</div><div class="wire" style="--n:0"></div><div class="node" style="--n:1">${ic("desktop")}</div><div class="wire" style="--n:1"></div><div class="node" style="--n:2">${ic("phone")}</div></div></div>`],
    ["dock", `<div class="dock col">${btn('data-go="guide"', "play", T.welcome.start, "lg")}<button class="skip" data-go="home">${T.nav.skip}</button></div>`],
  ],
  home: () => {
    const b = bt();
    return [
      ["bar", bar(`<span class="brand">${MARK("logo")}<span class="carve wm">${T.app}</span></span>`, `<button class="ibtn" data-pop="usb" style="opacity:.5" aria-label="${T.nav.usbSoon}">${ic("usb")}</button><button class="ibtn" data-go="settings" aria-label="${T.nav.settings}">${ic("settings")}</button>`)],
      ["banner", banner()],
      ["scroll", `<div class="scroll">${sdTile()}${chainCard()}${linkRows()}${S.phones.length ? `<div class="phones" aria-label="${T.home.phones}">${phoneRows()}</div>` : `<div class="empty"><button class="ghost" data-go="pair" aria-label="${T.home.pair}">${ic("phone", "s32")}</button></div>`}</div>`],
      ["dock", `<div class="dock">${btn('data-go="pair"', "pair", T.home.pair, "lg")}${b.ready ? "" : `<span class="badge dock-badge ${col(b.c)}">${ic("warning")}</span>`}</div>`],
    ];
  },
  pair: () => {
    const b = bt();
    const top = bar(`<button class="ibtn" data-go="home" aria-label="${T.nav.close}">${ic("l-x")}</button>`, `<button class="chip" data-pop="adapter" aria-label="${T.chain.steps.adapter}"><span class="${col(b.c)}" style="position:relative">${ic("bluetooth", "s20")}<i class="dot sm ${b.c === "ok" ? "" : b.c}"></i></span></button>`);
    let body;
    if (!b.ready) body = `<div class="center">${btVis(1)}<div class="t">${b.t}</div>${btDetail()}${b.st === "error" || b.st === "off" ? retry(T.bt.checkAgain) : ""}</div>`;
    else if (pair.st === "success") body = `<div class="center"><div class="big-ok">${CHECK()}</div><div class="t arrive" style="animation-delay:calc(var(--dur-med)*2)">${esc(pair.name)}</div>${btn('data-go="home"', "check", T.nav.done)}</div>`;
    else {
      const exp = pair.st === "expired";
      body = `<div class="center" style="gap:0"><h1 class="carve">${exp ? T.pair.expired : T.pair.title}</h1><div class="qrwrap">${qr(pair.view && pair.view.svg, exp)}</div><div class="expiry" ${exp ? 'style="opacity:.4"' : ""}>${exp ? "" : `<i style="animation-duration:${PAIR_TTL_MS}ms"></i>`}</div></div><div style="padding-bottom:var(--space-sm)">${chainCard()}</div>`;
    }
    return [["bar", top], ["body", body]];
  },
  guide: () => {
    const g = guide.step;
    const steps = `<ol class="steps" aria-label="${T.guide.aria}">` + [1, 2, 3, 4].map((i) => (i > 1 ? `<li class="cw ${guideDone(i - 1) ? "ok" : ""}" role="presentation"></li>` : "") + `<li class="${guideDone(i) ? "done" : ""}" ${i === g ? 'aria-current="step"' : ""} aria-label="${T.guide.step(i, guideDone(i))}">${guideDone(i) ? CHECK() : i}</li>`).join("") + "</ol>";
    const hit = S.presses > guide.pressBase;
    const body = [0,
      `<div class="gqr">${apkQr}</div><div class="xfer">${ic("download")}${ic("phone")}</div><div class="line">${T.guide.get}</div>`,
      `<div style="width:100%">${sdTile()}</div><div class="line">${S.sounddeck === "connected" ? T.guide.sdOn : T.guide.sdTurnOn}</div>`,
      pair.st === "success" ? `<div class="big-ok">${CHECK()}</div><div class="line">${esc(pair.name)}</div>`
        : !bt().ready ? `${btVis(1)}<div class="line">${bt().t}</div>${btDetail()}`
        : `${qr(pair.view && pair.view.svg, pair.st === "expired", "sm")}<div class="xfer">${pair.st === "expired" ? "" : '<span class="dots"><i></i><i></i><i></i></span>'}</div><div class="line">${T.guide.scan}</div>`,
      `<div style="position:relative"><div class="pads ${hit ? "hit" : ""}">${"<i></i>".repeat(9)}</div>${hit ? `<span class="badge st-ok hitok">${CHECK()}</span>` : ""}</div><div class="line">${hit ? T.guide.works : T.guide.tap}</div>`][g];
    const ok = g === 1 || guideDone(g), dis = ok ? "" : "disabled";
    return [
      ["bar", bar(g > 1 ? `<button class="ibtn" data-gprev aria-label="${T.nav.back}">${ic("l-back")}</button>` : '<span class="ibtn"></span>', `<button class="skip" data-go="home">${T.nav.skip}</button>`)],
      ["steps", steps],
      ["body", `<div class="gbody">${body}</div>`],
      ["dock", `<div class="dock">${g < 4 ? btn(`data-gnext ${dis}`, "l-next", T.nav.next, "lg") : btn(`data-go="home" ${dis}`, "check", T.nav.finish, "lg")}</div>`],
    ];
  },
  bt: () => {
    const b = bt();
    return [["bar", bar(back)], ["body", `<div class="center">${btVis(1)}<div class="t">${b.t}</div>${btDetail()}${b.st === "error" || b.st === "off" ? retry(T.bt.checkAgain) : ""}${b.st === "off" ? '<span class="dots shim"><i></i><i></i><i></i></span>' : ""}${btLog()}</div>`]];
  },
  settings: () => [
    ["bar", bar(`<span>${back}${title(T.settings.title)}</span>`)],
    ["rows", `<div class="rows scroll"><label class="row tap">${ic("power")}<b>${T.settings.autostart}</b><span class="toggle"><input type="checkbox" role="switch" id="auto" ${autostart ? "checked" : ""}><i></i></span></label><button class="row tap" data-go="launch">${ic("gateway")}<b>${T.settings.launcher}</b>${ic("l-next", "dim")}</button><button class="row tap" data-go="guide">${ic("play")}<b>${T.settings.guide}</b>${ic("l-next", "dim")}</button><div class="row">${ic("refresh")}<b>${esc(T.settings.version(S.version, S.mock))}</b>${upToDate ? `<span class="st-ok" title="${T.settings.upToDate}">${CHECK("ok-ic")}</span>` : ""}<button class="ibtn sm" data-check aria-label="${T.settings.check}" title="${T.settings.check}">${ic("download", "s20")}</button></div>${ccRow()}</div>`],
  ],
  launch: () => {
    const c = L && L.config, pre = c && c.presets[0], A = T.launch;
    const rows = !c ? "" : [
      `<label class="row wrap"><b>${A.browser}</b><select class="field" data-lbrowser><option value="">${A.sysDefault}</option>${L.browsers.map((b) => `<option value="${esc(b.id)}" ${c.browser === b.id ? "selected" : ""}>${esc(b.name)}</option>`).join("")}</select></label>`,
      `<div class="row wrap"><b>${A.jam}</b><input class="field" data-ljam value="${esc(c.jamUrl || "")}" placeholder="${A.jamPh}" aria-label="${A.jamAria}">${btn(`data-ljamsave aria-label="${A.saveJam}"`, "check", A.save, "sm")}</div>`,
      `<p class="note">${A.jamNote}</p>`,
      `<h2 class="carve-sm sub">${esc(A.preset(pre.name))}</h2>`,
      ...c.launchers.concat(c.jamUrl ? [{ id: "jam", name: A.jamName, target: { kind: "uri" } }] : []).map((l) => `<div class="row"><b>${esc(l.name)}</b><label class="toggle" title="${esc(A.preset(pre.name))}"><input type="checkbox" role="switch" data-lpre="${esc(l.id)}" aria-label="${esc(l.name)}" ${pre.launchers.includes(l.id) ? "checked" : ""}><i></i></label>${l.target.kind === "exe" ? `<button class="ibtn sm" data-ldel="${esc(l.id)}" aria-label="${esc(A.remove(l.name))}" title="${esc(A.remove(l.name))}">${ic("l-x", "s20")}</button>` : ""}</div>`),
      `<div class="row wrap"><b>${A.addTitle}</b><input class="field" data-lname placeholder="${A.name}" aria-label="${A.nameAria}" style="flex:1"><input class="field" data-lpath placeholder="${esc(A.pathPh)}" aria-label="${A.pathAria}" style="flex:2">${btn(`data-ladd aria-label="${A.addAria}"`, "plus", A.add, "sm")}</div>`,
    ].join("");
    return [["bar", bar(`<span><button class="ibtn" data-go="settings" aria-label="${T.nav.back}">${ic("l-back")}</button>${title(A.title)}</span>`)], ["rows", `<div class="scroll">${rows}${lerr ? `<div class="codechip mono">${esc(lerr)}</div>` : ""}</div>`]];
  },
};

// Claude Code hooks row (Settings). Nothing is written until the user presses the confirm button on the stele.
function ccRow() {
  const c = S.claude, C = T.cc;
  if (!c || !c.listening) return `<div class="row">${ic("warning")}<b>${C.name}<small>${C.unavailable}</small></b></div>`;
  if (cc.ask) {
    const rm = cc.ask === "remove";
    return `<div class="cc" role="group" aria-label="${C.aria}"><h2 class="carve">${rm ? C.askRemove : C.askInstall}</h2><p>${rm ? C.removeLead : C.installLead} <code>${esc(c.settingsPath)}</code>${rm ? C.removeTail : C.installTail}</p><div class="acts"><button class="skip" data-cc="cancel">${C.cancel}</button>${btn(`data-cc="${rm ? "remove" : "install"}"`, rm ? "trash" : "check", rm ? C.remove : C.install, "sm")}</div></div>`;
  }
  const st = { installed: "st-ok", outdated: "st-warn" }[c.hooks] || "";
  return `<div class="row">${ic("claude")}<b>${C.name}<small class="${st}">${esc(cc.msg || C.state[c.hooks])}${c.sessions ? C.running(c.sessions) : ""}</small></b>${btn(`data-cc="${c.hooks === "installed" ? "ask-remove" : "ask-install"}"`, "", c.hooks === "installed" ? C.remove : c.hooks === "outdated" ? C.reinstall : C.install, "sm")}</div>`;
}
async function ccAct(a) {
  if (a === "ask-install" || a === "ask-remove") { cc = { ask: a.slice(4), msg: "" }; return render(); }
  cc.ask = null;
  if (a === "install" || a === "remove") {
    cc.msg = await invoke(a === "install" ? "claude_install" : "claude_uninstall", { confirmed: true }).then(() => (a === "install" ? T.cc.connected : T.cc.removed)).catch((e) => String(e));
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
  if (!t || t.disabled) return;
  const d = t.dataset;
  if (d.act !== undefined) {
    const a = d.act; closePop();
    if (a === "bts") invoke("open_bt_settings").catch(() => {});
    else if (a === "firewall") { try { S.firewall = await invoke("fix_firewall"); fwMsg = ""; } catch { fwMsg = T.firewall.failed; } } // UAC declined or failed: say so, keep the button
    else if (a === "netsettings") invoke("open_network_settings").catch(() => {});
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
