use crate::{
    module::{Registry, SoundDeckModule},
    session,
    transport::{bluetooth::BluetoothTransport, tcp::TcpTransport, usb::UsbAoaTransport, Accept, Io, Ready, Transport},
};
use pairing::{Pairing, Store};
use protocol::PairingPayload;
use serde::Serialize;
use std::{collections::{BTreeMap, HashMap}, path::PathBuf, sync::{Arc, Mutex}, time::Duration};
use tokio::sync::watch;

pub struct Config {
    pub data_dir: PathBuf,
    pub version: String,
    /// Use the built-in fake SoundDeck instead of the real one.
    pub mock: bool,
    /// Dev-only plain TCP listener on loopback.
    pub dev_tcp: Option<u16>,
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
}
#[derive(Serialize, Clone)]
pub struct TransportView {
    pub name: &'static str,
    pub ok: bool,
    pub detail: String,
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
}
#[derive(Serialize)]
pub struct PairingView {
    pub svg: String,
    pub payload: PairingPayload,
    /// false when no Bluetooth address is known: the QR still works over USB.
    pub bt_ready: bool,
}

pub struct Companion {
    pub store: Store,
    pub registry: Registry,
    pub version: String,
    pc_name: String,
    mock: bool,
    connected: Mutex<HashMap<String, usize>>,
    transports: Mutex<BTreeMap<&'static str, (bool, String)>>,
    changed: watch::Sender<u64>,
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
        let me = Arc::new(Self {
            store: Store::open(&cfg.data_dir)?,
            registry,
            version: cfg.version,
            pc_name: gethostname::gethostname().to_string_lossy().into_owned(),
            mock: cfg.mock,
            connected: Default::default(),
            transports: Default::default(),
            changed: watch::channel(0).0,
        });
        for m in me.registry.all() {
            let (me, mut rx) = (me.clone(), m.watch());
            tokio::spawn(async move {
                while rx.changed().await.is_ok() {
                    me.notify();
                }
            });
        }
        let mut ts: Vec<Arc<dyn Transport>> = vec![Arc::new(BluetoothTransport), Arc::new(UsbAoaTransport)];
        if let Some(p) = cfg.dev_tcp {
            ts.push(Arc::new(TcpTransport(p)));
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
            tokio::spawn(session::run(a.clone(), io, label));
        });
        let ready: Ready = Arc::new(move |addr| r.set_transport(name, true, addr.to_string()));
        tokio::spawn(async move {
            loop {
                let err = t.serve(accept.clone(), ready.clone()).await.err().map(|e| e.to_string()).unwrap_or_default();
                tracing::warn!("transport {name}: {err}");
                self.set_transport(name, false, err);
                tokio::time::sleep(Duration::from_secs(15)).await;
            }
        });
    }
    fn set_transport(&self, name: &'static str, ok: bool, detail: String) {
        self.transports.lock().unwrap().insert(name, (ok, detail));
        self.notify();
    }
    pub(crate) fn notify(&self) {
        self.changed.send_modify(|n| *n += 1);
    }
    pub fn subscribe(&self) -> watch::Receiver<u64> {
        self.changed.subscribe()
    }
    pub(crate) fn phone_connected(&self, id: &str, up: bool) {
        let mut c = self.connected.lock().unwrap();
        let n = c.entry(id.into()).or_default();
        *n = if up { *n + 1 } else { n.saturating_sub(1) };
        drop(c);
        self.notify();
    }

    pub fn state(&self) -> UiState {
        let c = self.connected.lock().unwrap();
        UiState {
            version: self.version.clone(),
            pc_name: self.pc_name.clone(),
            mock: self.mock,
            sounddeck: self.registry.get("sounddeck").map(|m| m.status().to_string()).unwrap_or_default(),
            phones: self
                .store
                .confirmed()
                .into_iter()
                .map(|p| PhoneView { connected: c.get(&p.id).is_some_and(|n| *n > 0), id: p.id, label: p.label, last_seen_ms: p.last_seen_ms })
                .collect(),
            transports: self.transports.lock().unwrap().iter().map(|(n, (ok, d))| TransportView { name: n, ok: *ok, detail: d.clone() }).collect(),
        }
    }

    fn payload(&self, p: &Pairing) -> PairingPayload {
        let bt = self.transports.lock().unwrap().get("bluetooth").filter(|t| t.0).map(|t| t.1.clone()).unwrap_or_default();
        PairingPayload { v: protocol::VERSION, name: self.pc_name.clone(), bt, secret: p.secret.clone() }
    }
    /// New pairing + QR. The QR is the only place the secret leaves this process.
    pub fn begin_pairing(&self) -> anyhow::Result<PairingView> {
        let payload = self.payload(&self.store.begin()?);
        let svg = qrcode::QrCode::new(serde_json::to_vec(&payload)?)?.render::<qrcode::render::svg::Color>().min_dimensions(260, 260).quiet_zone(true).build();
        Ok(PairingView { svg, bt_ready: !payload.bt.is_empty(), payload })
    }
    /// Dev: fixed pairing payload (JSON) that a developer can paste into the Android app.
    pub fn dev_pairing_json(&self) -> anyhow::Result<String> {
        Ok(serde_json::to_string(&self.payload(&self.store.ensure_dev()?))?)
    }
    pub fn forget(&self, id: &str) -> anyhow::Result<()> {
        self.store.forget(id)?;
        self.notify(); // sessions of a forgotten phone end at their next reconnect
        Ok(())
    }
}
