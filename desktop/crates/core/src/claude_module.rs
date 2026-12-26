//! "claude" module: phone sees what Claude Code is doing on this PC (see the `claude` crate and docs/protocol.md).
//! Also holds the receiver's config (port + token in `<data_dir>/claude.json`) and the install/uninstall actions the UI calls.
use crate::module::Module;
use claude::{hooks, Tracker};
use serde::Serialize;
use serde_json::Value;
use std::{path::{Path, PathBuf}, sync::Arc};
use tokio::sync::{mpsc, watch};

const DEFAULT_PORT: u16 = 41735;

pub struct ClaudeCtl {
    pub tracker: Arc<Tracker>,
    /// None = the receiver could not start (module status "unavailable").
    port: Option<u16>,
    token: String,
    settings: Option<PathBuf>,
}

#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct ClaudeView {
    /// receiver is listening
    pub listening: bool,
    pub hooks: hooks::Status,
    /// the settings file we would write (shown in the confirm dialog)
    pub settings_path: String,
    pub sessions: usize,
}

fn load_or_create(dir: &Path) -> anyhow::Result<(u16, String)> {
    let p = dir.join("claude.json");
    if let Ok(s) = std::fs::read_to_string(&p) {
        if let Ok(v) = serde_json::from_str::<Value>(&s) {
            if let (Some(port), Some(t)) = (v["port"].as_u64().and_then(|p| u16::try_from(p).ok()), v["token"].as_str().filter(|t| t.len() >= 32)) { return Ok((port, t.into())) }
        }
    }
    save(dir, DEFAULT_PORT, &protocol::new_secret())
}
fn save(dir: &Path, port: u16, token: &str) -> anyhow::Result<(u16, String)> {
    let mut f = tempfile::NamedTempFile::new_in(dir)?; // 0600 on unix by default
    std::io::Write::write_all(&mut f, serde_json::json!({"port":port,"token":token}).to_string().as_bytes())?;
    f.persist(dir.join("claude.json"))?;
    Ok((port, token.into()))
}

impl ClaudeCtl {
    pub async fn start(data_dir: &Path) -> Arc<Self> {
        let tracker = Arc::new(Tracker::default());
        let settings = std::env::var_os("KON_CLAUDE_SETTINGS").map(PathBuf::from).or_else(hooks::settings_path);
        let started = async {
            let (want, token) = load_or_create(data_dir)?;
            // preferred port busy: take any free one and remember it (status then reads "outdated" until hooks are reinstalled)
            let r = match claude::start(want, token.clone(), tracker.clone()).await {
                Ok(r) => r,
                Err(e) => { tracing::warn!("claude receiver on {want}: {e}; trying a free port"); claude::start(0, token.clone(), tracker.clone()).await? }
            };
            if r.port != want { save(data_dir, r.port, &token)?; }
            anyhow::Ok((r.port, token))
        };
        let (port, token) = match started.await {
            Ok((p, t)) => (Some(p), t),
            Err(e) => { tracing::warn!("claude receiver unavailable: {e}"); (None, String::new()) }
        };
        Arc::new(Self { tracker, port, token, settings })
    }

    pub fn view(&self) -> ClaudeView {
        let path = self.settings.clone().unwrap_or_default();
        let hooks = match (&self.settings, self.port) {
            (Some(p), Some(port)) => hooks::status(p, port, &self.token).unwrap_or(hooks::Status::NotInstalled),
            _ => hooks::Status::NotInstalled,
        };
        ClaudeView { listening: self.port.is_some(), hooks, settings_path: path.display().to_string(), sessions: self.tracker.len() }
    }
    /// Only call after the user confirmed in the UI. Returns the backup path, if a file existed.
    pub fn install(&self) -> anyhow::Result<Option<String>> {
        let (Some(p), Some(port)) = (&self.settings, self.port) else { anyhow::bail!("Claude Code monitoring is not available") };
        Ok(hooks::install(p, port, &self.token)?.map(|b| b.display().to_string()))
    }
    pub fn uninstall(&self) -> anyhow::Result<usize> {
        let p = self.settings.as_ref().ok_or_else(|| anyhow::anyhow!("no home folder"))?;
        Ok(hooks::uninstall(p)?.0)
    }
}

pub struct ClaudeModule(pub Arc<ClaudeCtl>);
impl Module for ClaudeModule {
    fn name(&self) -> &'static str { "claude" }
    fn status(&self) -> &'static str { if self.0.port.is_some() { "listening" } else { "unavailable" } }
    fn watch(&self) -> watch::Receiver<&'static str> { watch::channel(self.status()).1 }
    fn attach(&self, mut from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
        let t = self.0.tracker.clone();
        tokio::spawn(async move {
            let mut rx = t.subscribe();
            loop {
                if to_phone.send(t.snapshot()).await.is_err() { return }
                tokio::select! {
                    c = rx.changed() => if c.is_err() { return },
                    m = from_phone.recv() => if m.is_none() { return }, // read-only module: phone messages are ignored
                }
            }
        });
    }
}
