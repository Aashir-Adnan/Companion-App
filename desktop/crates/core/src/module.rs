//! A module = one feature the phone can use (SoundDeck now; others plug in via `Registry::add`).
//! The phone addresses a module through the envelope `module` field; unknown modules are ignored.
use serde_json::Value;
use sounddeck::SoundDeck;
use std::sync::Arc;
use tokio::sync::{mpsc, watch};

pub trait Module: Send + Sync {
    fn name(&self) -> &'static str;
    /// Short status word reported in `core.ready`/`core.status` and shown in the UI.
    fn status(&self) -> &'static str;
    fn watch(&self) -> watch::Receiver<&'static str>;
    /// Attach one phone. Messages are module payloads without the envelope. Must end its work
    /// when `from_phone` closes (phone disconnected).
    fn attach(&self, from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>);
}

#[derive(Default, Clone)]
pub struct Registry(Vec<Arc<dyn Module>>);
impl Registry {
    pub fn add(&mut self, m: Arc<dyn Module>) {
        self.0.push(m);
    }
    pub fn all(&self) -> &[Arc<dyn Module>] {
        &self.0
    }
    pub fn get(&self, name: &str) -> Option<&Arc<dyn Module>> {
        self.0.iter().find(|m| m.name() == name)
    }
}

pub struct SoundDeckModule {
    sd: Arc<SoundDeck>,
    status: watch::Sender<&'static str>,
}
impl SoundDeckModule {
    pub fn new(sd: Arc<SoundDeck>) -> Arc<Self> {
        let (status, _) = watch::channel(sd.status().as_str());
        let m = Arc::new(Self { sd: sd.clone(), status });
        let (me, mut rx) = (m.clone(), sd.watch());
        tokio::spawn(async move {
            while rx.changed().await.is_ok() {
                let s = rx.borrow_and_update().as_str();
                me.status.send_replace(s);
            }
        });
        m
    }
}
impl Module for SoundDeckModule {
    fn name(&self) -> &'static str {
        "sounddeck"
    }
    fn status(&self) -> &'static str {
        *self.status.borrow()
    }
    fn watch(&self) -> watch::Receiver<&'static str> {
        self.status.subscribe()
    }
    fn attach(&self, from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
        tokio::spawn(self.sd.clone().run_session(from_phone, to_phone));
    }
}

/// What is playing on the PC: info + transport + system volume (see the `media` crate).
pub struct MediaModule(Arc<dyn media::Backend>);
impl MediaModule {
    pub fn new(b: Arc<dyn media::Backend>) -> Arc<Self> {
        Arc::new(Self(b))
    }
}
impl Module for MediaModule {
    fn name(&self) -> &'static str {
        "media"
    }
    fn status(&self) -> &'static str {
        if self.0.supported() { "connected" } else { "unavailable" }
    }
    fn watch(&self) -> watch::Receiver<&'static str> {
        watch::channel(self.status()).1 // never changes: support is fixed per OS (sender dropped, receiver stays valid)
    }
    fn attach(&self, from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
        if self.0.supported() {
            tokio::spawn(media::run_session(self.0.clone(), from_phone, to_phone));
        }
    }
}

/// One-tap launcher: the phone sends ids only; what they open lives on the PC (see the `launch` crate).
pub struct LaunchModule(pub Arc<launch::Engine>);
impl Module for LaunchModule {
    fn name(&self) -> &'static str {
        "launch"
    }
    fn status(&self) -> &'static str {
        "connected"
    }
    fn watch(&self) -> watch::Receiver<&'static str> {
        watch::channel(self.status()).1
    }
    fn attach(&self, from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
        tokio::spawn(launch::run_session(self.0.clone(), from_phone, to_phone));
    }
}

/// League of Legends queue/match state (read-only, see the `league` crate). Status `connected` =
/// the League client is open; `not-running` is a normal state.
pub struct MatchModule {
    league: Arc<league::League>,
    status: watch::Sender<&'static str>,
}
fn league_status(s: &league::Snapshot) -> &'static str {
    if s.running { "connected" } else { "not-running" }
}
impl MatchModule {
    pub fn new(league: Arc<league::League>) -> Arc<Self> {
        let m = Arc::new(Self { status: watch::channel(league_status(&league.snapshot())).0, league: league.clone() });
        let (me, mut rx) = (m.clone(), league.watch());
        tokio::spawn(async move {
            while rx.changed().await.is_ok() {
                let s = league_status(&rx.borrow_and_update());
                me.status.send_replace(s);
            }
        });
        m
    }
}
impl Module for MatchModule {
    fn name(&self) -> &'static str {
        "match"
    }
    fn status(&self) -> &'static str {
        *self.status.borrow()
    }
    fn watch(&self) -> watch::Receiver<&'static str> {
        self.status.subscribe()
    }
    fn attach(&self, from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
        tokio::spawn(league::run_session(self.league.clone(), from_phone, to_phone));
    }
}
