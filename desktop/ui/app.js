const { invoke } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);
const reduce = matchMedia("(prefers-reduced-motion: reduce)");

const SD = {
  connected: ["connected", null],
  disabled: ["External control is off", "In SoundDeck, open Settings → External control and turn it on. This window updates by itself."],
  "not-running": ["not running", "Start Sound Deck Studio on this computer."],
};
let state = null, pairingOpen = false, knownPhones = new Set();

// Arrival: rise-and-fade (transform + opacity only).
function arrive(el) { el.classList.remove("enter"); void el.offsetWidth; el.classList.add("enter"); }
function show(el) { if (el.hidden) { el.hidden = false; arrive(el); } }

// FLIP: after `mutate()` changes the list, remaining rows glide to their new place (transform only).
function flip(list, mutate) {
  const before = new Map([...list.children].map((c) => [c.dataset.id, c.getBoundingClientRect().top]));
  mutate();
  if (reduce.matches) return;
  for (const c of list.children) {
    const dy = before.has(c.dataset.id) ? before.get(c.dataset.id) - c.getBoundingClientRect().top : 0;
    if (dy) c.animate([{ transform: `translateY(${dy}px)` }, { transform: "none" }], { duration: 240, easing: "cubic-bezier(.2,.8,.2,1)" });
  }
}

// Hold ~600ms to confirm; release cancels. Works for pointer and Space/Enter.
function holdToConfirm(btn, onDone) {
  let t = null;
  const stop = () => { clearTimeout(t); btn.classList.remove("holding"); };
  const start = () => { if (t) return; btn.classList.add("holding"); t = setTimeout(() => { t = null; stop(); onDone(); }, 600); };
  const end = () => { stop(); t = null; };
  btn.addEventListener("pointerdown", start);
  for (const e of ["pointerup", "pointerleave", "pointercancel", "blur"]) btn.addEventListener(e, end);
  btn.addEventListener("keydown", (e) => { if (e.key === " " || e.key === "Enter") { e.preventDefault(); start(); } });
  btn.addEventListener("keyup", end);
}

function ago(ms) {
  if (!ms) return "never connected";
  const m = Math.round((Date.now() - ms) / 60000);
  return m < 1 ? "just now" : m < 60 ? `${m} min ago` : m < 1440 ? `${Math.round(m / 60)} h ago` : `${Math.round(m / 1440)} d ago`;
}

function render(s) {
  const first = !state;
  state = s;
  $("ver").textContent = "v" + s.version + (s.mock ? " · mock mode" : "");
  const [word, help] = SD[s.sounddeck] || ["unknown", null];
  $("sd-dot").className = "dot " + s.sounddeck;
  $("sd-word").textContent = word;
  const h = $("sd-help");
  if (help) { h.textContent = help; show(h); } else h.hidden = true;

  const list = $("phones");
  const ids = new Set(s.phones.map((p) => p.id));
  flip(list, () => {
    for (const c of [...list.children]) if (!ids.has(c.dataset.id)) c.remove();
    for (const p of s.phones) {
      let li = [...list.children].find((c) => c.dataset.id === p.id);
      if (!li) {
        li = document.createElement("li");
        li.dataset.id = p.id;
        li.innerHTML = '<span class="name"></span>';
        const b = document.createElement("button");
        b.className = "btn small forget"; b.textContent = "Hold to forget";
        holdToConfirm(b, () => { li.classList.add("leave"); setTimeout(() => invoke("forget_phone", { id: p.id }), reduce.matches ? 0 : 120); });
        li.append(b);
        list.append(li);
        if (!first) arrive(li);
      }
      li.querySelector(".name").innerHTML = "";
      li.querySelector(".name").append(p.label, Object.assign(document.createElement("small"), { textContent: p.connected ? "connected now" : "last seen " + ago(p.lastSeenMs) }));
    }
  });
  const empty = !s.phones.length;
  if (empty && $("phones-empty").hidden) show($("phones-empty")); else if (!empty) $("phones-empty").hidden = true;

  // a new phone appeared while the QR is up => success
  if (pairingOpen && s.phones.some((p) => !knownPhones.has(p.id))) pairedOk();
  knownPhones = ids;
  $("transports").textContent = s.transports.map((t) => `${t.name}: ${t.ok ? "ready" : "unavailable"}${t.ok && t.detail ? " (" + t.detail + ")" : ""}`).join(" · ");
}

function pairedOk() {
  $("qr").hidden = $("qr-hint").hidden = $("qr-warn").hidden = true;
  const ok = $("paired-ok"); ok.hidden = false; void ok.offsetWidth; ok.classList.add("show");
}

$("pair").onclick = async () => {
  const v = await invoke("start_pairing");
  pairingOpen = true;
  $("qr").innerHTML = v.svg; $("qr").hidden = $("qr-hint").hidden = false;
  $("qr-warn").hidden = v.bt_ready; $("paired-ok").hidden = true; $("paired-ok").classList.remove("show");
  $("qr-panel").hidden = false; arrive($("qr-panel"));
};
$("qr-close").onclick = () => { pairingOpen = false; $("qr-panel").hidden = true; $("qr").innerHTML = ""; };

$("autostart").onchange = (e) => invoke("set_autostart", { on: e.target.checked });

// Update banner: never blocks, dismissible.
listen("update", (e) => {
  $("banner-text").textContent = `Update available — v${e.payload.version}`;
  show($("banner"));
});
$("upd-later").onclick = () => { $("banner").hidden = true; };
$("upd-install").onclick = async (e) => {
  e.target.disabled = true; e.target.textContent = "Installing…";
  try { await invoke("install_update"); } catch (err) { e.target.disabled = false; e.target.textContent = "Install"; $("banner-text").textContent = "Update failed: " + err; }
};

listen("state", (e) => render(e.payload));
(async () => {
  knownPhones = new Set((await invoke("get_state")).phones.map((p) => p.id));
  render(await invoke("get_state"));
  $("autostart").checked = await invoke("get_autostart");
})();
