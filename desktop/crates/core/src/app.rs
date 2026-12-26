use crate::{
    claude_module::{ClaudeCtl, ClaudeModule, ClaudeView},
    module::{LaunchModule, MatchModule, MediaModule, Registry, SoundDeckModule},
    session,
    firewall::Firewall,
    transport::{bluetooth::BluetoothTransport, tcp::TcpTransport, usb::UsbAoaTransport, wifi::WifiTransport, Accept, Io, Log, Report, State, Transport, Unavailable},
};
use pairing::{Pairing, Store};
use protocol::PairingPayload;
use serde::Serialize;
use std::{collections::{BTreeMap, HashMap, VecDeque}, path::PathBuf, sync::{Arc, Mutex}, time::Duration};
use tokio::sync::watch;

pub struct Config {
    pub data_dir: PathBuf,
    pub version: String,
    /// Use the built-in fake SoundDeck instead of the real one.
    pub mock: bool,
    /// Dev-only TCP listener on loopback (v2 encrypted handshake required, like Wi-Fi).
    pub dev_tcp: Option<u16>,
    /// Wi-Fi (LAN) listener + DNS-SD advert on this preferred port (protocol::LAN_PORT); None = off.
    pub lan: Option<u16>,
}
impl Config {
    pub fn default_data_dir() -> PathBuf {
        dirs::data_dir().unwrap_or_else(std::env::temp_dir).join("companion-app")
    }
}

#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct PhoneView {
    pub id: String,
    pub label: String,
    pub last_seen_ms: Option<u64>,
    pub connected: bool,
    /// transport of the newest live session ("wifi" | "bluetooth" | ...), None when not connected
    pub via: Option<&'static str>,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct TransportView {
    pub name: &'static str,
    /// state == Ready
    pub ok: bool,
    pub state: State,
    /// newest last: diagnostics (adapter, bind/advertise results, connections, handshakes)
    pub events: Vec<String>,
    /// most recent failure line, if any
    pub last_error: Option<String>,
    /// the newest handshake attempt on this transport failed (wrong code / timeout) and none succeeded since
    pub secure_failed: bool,
    pub detail: String,
}
fn secure_failed(events: &VecDeque<String>) -> bool {
    events.iter().rev().find_map(|e| if e.contains("handshake ok") { Some(false) } else if e.contains("handshake failed") || e.contains("auth timeout") { Some(true) } else { None }).unwrap_or(false)
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn secure_failed_tracks_newest_handshake() {
        let v = |l: &[&str]| l.iter().map(|s| s.to_string()).collect::<VecDeque<_>>();
        assert!(!secure_failed(&v(&[])));
        assert!(secure_failed(&v(&["handshake ok with A", "Phone ended: handshake failed"])));
        assert!(!secure_failed(&v(&["x ended: auth timeout", "handshake ok with A"])));
    }
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct UiState {
    pub version: String,
    pub pc_name: String,
    pub mock: bool,
    /// "connected" | "disabled" | "not-running"
    pub sounddeck: String,
    pub phones: Vec<PhoneView>,
    pub transports: Vec<TransportView>,
    /// count of pad presses seen from phones (the first-run guide waits for it to grow)
    pub presses: u64,
    pub claude: ClaudeView,
    /// Windows firewall for the Wi-Fi listener ("not-applicable" elsewhere)
    pub firewall: Firewall,
}
#[derive(Serialize)]
pub struct PairingView {
    pub svg: String,
    pub payload: PairingPayload,
    /// state == Ready (the QR carries the address in `Ready` and `Off`).
    pub bt_ready: bool,
    pub bt_state: State,
    /// message for NoAdapter/Unsupported/Error, address for Ready/Off
    pub bt_detail: String,
}

pub fn qr_svg(text: &str) -> anyhow::Result<String> {
    Ok(qrcode::QrCode::new(text.as_bytes())?.render::<qrcode::render::svg::Color>().min_dimensions(260, 260).quiet_zone(true).build())
}

pub struct Companion {
    pub store: Store,
    pub registry: Registry,
    pub claude: Arc<ClaudeCtl>,
    /// Launcher settings + engine; the desktop UI edits it, the phone can only run ids from it.
    pub launch: Arc<launch::Engine>,
    pub version: String,
    pc_name: String,
    mock: bool,
    /// live sessions per phone id: their transports, newest last (two during a Wi-Fi <-> Bluetooth hand-over)
    connected: Mutex<HashMap<String, Vec<&'static str>>>,
    transports: Mutex<BTreeMap<&'static str, (State, String)>>,
    events: Mutex<BTreeMap<&'static str, (VecDeque<String>, Option<String>)>>,
    changed: watch::Sender<u64>,
    presses: std::sync::atomic::AtomicU64,
    /// ids of forgotten phones; live sessions of that phone end when they see theirs
    forgotten: tokio::sync::broadcast::Sender<String>,
    pub(crate) lockout: crate::lockout::Lockout,
    /// handshakes in progress (capped on network transports)
    pub(crate) pending: std::sync::atomic::AtomicUsize,
    /// recent command `mid`s per phone (shared by all its sessions, so a replay after a switch runs once)
    seen: Mutex<HashMap<String, VecDeque<String>>>,
    firewall: Mutex<Firewall>,
}

impl Companion {
    pub async fn start(cfg: Config) -> anyhow::Result<Arc<Self>> {
        let source = if cfg.mock {
            sounddeck::Source::Fixed(sounddeck::mock::start().await?.discovery)
        } else {
            sounddeck::Source::File
        };
        let mut registry = Registry::default();
        registry.add(SoundDeckModule::new(sounddeck::SoundDeck::new(source, &cfg.version)));
        registry.add(MediaModule::new(if cfg.mock { media::mock::Mock::new().0 } else { media::default_backend() }));
        std::fs::create_dir_all(&cfg.data_dir)?;
        let claude = ClaudeCtl::start(&cfg.data_dir).await;
        registry.add(Arc::new(ClaudeModule(claude.clone())));
        let launch = launch::Engine::open(cfg.data_dir.join("launch.json"), if cfg.mock { launch::mock::Mock::new() } else { launch::default_backend() });
        registry.add(Arc::new(LaunchModule(launch.clone())));
        let league = if cfg.mock {
            let dir = cfg.data_dir.join("league-mock");
            std::fs::create_dir_all(&dir)?;
            league::mock::Lcu::start(&dir).await.demo();
            league::League::start(vec![dir])
        } else {
            league::League::start(league::candidate_dirs())
        };
        registry.add(MatchModule::new(league));
        let me = Arc::new(Self {
            launch,
            store: Store::open(&cfg.data_dir)?,
            registry,
            claude,
            version: cfg.version,
            pc_name: gethostname::gethostname().to_string_lossy().into_owned(),
            mock: cfg.mock,
            connected: Default::default(),
            transports: Default::default(),
            events: Default::default(),
            changed: watch::channel(0).0,
            presses: Default::default(),
            forgotten: tokio::sync::broadcast::channel(16).0,
            lockout: Default::default(),
            pending: Default::default(),
            seen: Default::default(),
            firewall: Mutex::new(if cfg!(windows) { Firewall::Unknown } else { Firewall::NotApplicable }),
        });
        for m in me.registry.all() {
            let (me, mut rx) = (me.clone(), m.watch());
            tokio::spawn(async move {
                while rx.changed().await.is_ok() {
                    me.notify();
                }
            });
        }
        let (me2, mut crx) = (me.clone(), me.claude.tracker.subscribe());
        tokio::spawn(async move {
            while crx.changed().await.is_ok() {
                me2.notify(); // session count in the UI
            }
        });
        let mut ts: Vec<Arc<dyn Transport>> = vec![Arc::new(BluetoothTransport), Arc::new(UsbAoaTransport)];
        if let Some(p) = cfg.dev_tcp {
            ts.push(Arc::new(TcpTransport(p)));
        }
        if let Some(port) = cfg.lan {
            let w = Arc::downgrade(&me);
            ts.push(Arc::new(WifiTransport { instance: me.pc_name.clone(), port, enabled: Arc::new(move || w.upgrade().is_some_and(|a| !a.store.secrets().is_empty())) }));
            if cfg!(windows) {
                let me = me.clone();
                tokio::spawn(async move {
                    loop {
                        if let Ok(f) = tokio::task::spawn_blocking(crate::firewall::status).await {
                            me.set_firewall(f);
                        }
                        tokio::time::sleep(Duration::from_secs(30)).await;
                    }
                });
            }
        }
        for t in ts {
            me.clone().run_transport(t);
        }
        Ok(me)
    }

    fn run_transport(self: Arc<Self>, t: Arc<dyn Transport>) {
        let name = t.name();
        let (a, r) = (self.clone(), self.clone());
        let accept: Accept = Arc::new(move |io: Io, label| {
            tokio::spawn(session::run(a.clone(), io, label, name));
        });
        let l = self.clone();
        let log: Log = Arc::new(move |m| l.event(name, m));
        let report: Report = Arc::new(move |st, d| r.set_transport(name, st, d.to_string()));
        tokio::spawn(async move {
            loop {
                let (st, msg) = match t.serve(accept.clone(), report.clone(), log.clone()).await {
                    Err(e) => match e.downcast_ref::<Unavailable>() {
                        Some(Unavailable(st, m)) => (*st, m.clone()),
                        None => (State::Error, e.to_string()),
                    },
                    Ok(()) => (State::Error, "stopped".into()),
                };
                tracing::warn!("transport {name}: {st:?}: {msg}");
                self.event(name, &format!("{st:?}: {msg}"));
                self.set_transport(name, st, msg);
                tokio::time::sleep(Duration::from_secs(5)).await;
            }
        });
    }
    fn set_transport(&self, name: &'static str, st: State, detail: String) {
        if self.transports.lock().unwrap().insert(name, (st, detail.clone())) != Some((st, detail)) {
            self.notify();
        }
    }
    /// Diagnostics line for a transport: kept (last 30) for the UI and written to the log file.
    /// Failure lines ("FAILED", handshake failures, Error/NoAdapter/Unsupported states) also become `last_error`.
    pub fn event(&self, name: &'static str, msg: &str) {
        tracing::info!("[{name}] {msg}");
        let secs = std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0) % 86400;
        let line = format!("{:02}:{:02}:{:02}Z {msg}", secs / 3600, secs / 60 % 60, secs % 60);
        let bad = ["FAILED", "handshake failed", "auth timeout", "locked out"].iter().any(|k| msg.contains(k)) || ["Error:", "NoAdapter:", "Unsupported:"].iter().any(|k| msg.starts_with(k));
        {
            let mut ev = self.events.lock().unwrap();
            let e = ev.entry(name).or_default();
            if e.0.len() >= 30 {
                e.0.pop_front();
            }
            if bad {
                e.1 = Some(line.clone());
            }
            e.0.push_back(line);
        }
        self.notify();
    }
    /// Record a command id; true if this phone already sent it (a replay after a transport switch).
    pub(crate) fn seen_before(&self, phone: &str, mid: &str) -> bool {
        let mut s = self.seen.lock().unwrap();
        let q = s.entry(phone.to_string()).or_default();
        if q.iter().any(|m| m == mid) {
            return true;
        }
        if q.len() >= 512 {
            q.pop_front();
        }
        q.push_back(mid.to_string());
        false
    }
    pub fn set_firewall(&self, f: Firewall) {
        if std::mem::replace(&mut *self.firewall.lock().unwrap(), f) != f {
            self.notify();
        }
    }
    pub(crate) fn note_press(&self) {
        self.presses.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        self.notify();
    }
    pub(crate) fn notify(&self) {
        self.changed.send_modify(|n| *n += 1);
    }
    pub(crate) fn forgotten(&self) -> tokio::sync::broadcast::Receiver<String> {
        self.forgotten.subscribe()
    }
    pub fn subscribe(&self) -> watch::Receiver<u64> {
        self.changed.subscribe()
    }
    pub(crate) fn phone_connected(&self, id: &str, transport: &'static str, up: bool) {
        let mut c = self.connected.lock().unwrap();
        let v = c.entry(id.into()).or_default();
        if up {
            v.push(transport);
        } else if let Some(i) = v.iter().position(|t| *t == transport) {
            v.remove(i);
        }
        drop(c);
        self.notify();
    }

    pub fn state(&self) -> UiState {
        let c = self.connected.lock().unwrap();
        UiState {
            presses: self.presses.load(std::sync::atomic::Ordering::Relaxed),
            claude: self.claude.view(),
            firewall: *self.firewall.lock().unwrap(),
            version: self.version.clone(),
            pc_name: self.pc_name.clone(),
            mock: self.mock,
            sounddeck: self.registry.get("sounddeck").map(|m| m.status().to_string()).unwrap_or_default(),
            phones: self
                .store
                .confirmed()
                .into_iter()
                .map(|p| {
                    let via = c.get(&p.id).and_then(|v| v.last().copied());
                    PhoneView { connected: via.is_some(), via, id: p.id, label: p.label, last_seen_ms: p.last_seen_ms }
                })
                .collect(),
            transports: {
                let ev = self.events.lock().unwrap();
                self.transports
                    .lock()
                    .unwrap()
                    .iter()
                    .map(|(n, (st, d))| {
                        let e = ev.get(n);
                        TransportView { name: n, ok: *st == State::Ready, state: *st, detail: d.clone(), events: e.map(|e| e.0.iter().cloned().collect()).unwrap_or_default(), last_error: e.and_then(|e| e.1.clone()), secure_failed: e.is_some_and(|e| secure_failed(&e.0)) }
                    })
                    .collect()
            },
        }
    }

    fn bt(&self) -> Option<(State, String)> {
        self.transports.lock().unwrap().get("bluetooth").cloned()
    }
    fn payload(&self, p: &Pairing) -> PairingPayload {
        let bt = self.bt().filter(|t| matches!(t.0, State::Ready | State::Off)).map(|t| t.1).unwrap_or_default();
        // the port as it is now; the phone re-resolves the address (and port) by DNS-SD name each time
        let lan = self.transports.lock().unwrap().get("wifi").filter(|t| t.0 == State::Ready).and_then(|t| t.1.split([',', ' ']).next()?.rsplit(':').next()?.parse().ok());
        PairingPayload { v: protocol::QR_VERSION, name: self.pc_name.clone(), bt, secret: p.secret.clone(), lan }
    }
    /// New pairing + QR. The QR is the only place the secret leaves this process.
    pub fn begin_pairing(&self) -> anyhow::Result<PairingView> {
        self.lockout.clear(); // a phone that failed with a stale pairing must be able to pair again now
        let payload = self.payload(&self.store.begin()?);
        let svg = qrcode::QrCode::new(serde_json::to_vec(&payload)?)?.render::<qrcode::render::svg::Color>().min_dimensions(260, 260).quiet_zone(true).build();
        let (bt_state, bt_detail) = self.bt().unwrap_or((State::Error, "Bluetooth is starting".into()));
        Ok(PairingView { svg, bt_ready: bt_state == State::Ready, bt_state, bt_detail, payload })
    }
    /// Dev: fixed pairing payload (JSON) that a developer can paste into the Android app.
    pub fn dev_pairing_json(&self) -> anyhow::Result<String> {
        Ok(serde_json::to_string(&self.payload(&self.store.ensure_dev()?))?)
    }
    /// UI actions for the Claude Code hooks (the UI asks the user to confirm first).
    pub fn claude_install(&self) -> anyhow::Result<Option<String>> {
        let r = self.claude.install();
        self.notify();
        r
    }
    pub fn claude_uninstall(&self) -> anyhow::Result<usize> {
        let r = self.claude.uninstall();
        self.notify();
        r
    }
    pub fn forget(&self, id: &str) -> anyhow::Result<()> {
        self.store.forget(id)?;
        let _ = self.forgotten.send(id.to_string()); // drops that phone's live connection now
        self.notify();
        Ok(())
    }
}
