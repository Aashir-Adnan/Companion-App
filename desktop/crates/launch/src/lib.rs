//! "launch" module: one tap on the phone starts apps on the PC.
//! Security model: the phone sends only an id. Every launcher/preset lives in `launch.json` on the PC,
//! is edited only in the desktop UI, and unknown ids are rejected. Runs are debounced and logged.
use async_trait::async_trait;
use serde::Serialize;
use serde_json::{json, Value};
use std::{collections::HashMap, path::PathBuf, sync::{Arc, Mutex}, time::{Duration, Instant}};
use tokio::sync::{mpsc, watch};

pub mod mock;
mod model;
mod sys;
mod validate;
pub use model::*;
pub use validate::{spotify_url, valid_exe_path, valid_process, valid_uri};

/// The same id may not run again within this window (double taps, a stuck button, a flooding phone).
pub const DEBOUNCE: Duration = Duration::from_millis(2500);

#[derive(Serialize, Clone, Debug, PartialEq)]
pub struct Browser {
    pub id: String,
    pub name: String,
    /// Executable path (Windows) or desktop-file id (Linux). Only ever taken from our own enumeration.
    #[serde(skip)]
    pub exec: String,
}

/// A fully resolved action, built only from PC-side config.
#[derive(Clone, Debug, PartialEq)]
pub enum Open {
    Exe { path: String, args: Vec<String> },
    Uri(String),
    Browser { browser: Browser, url: Option<String> },
}

#[async_trait]
pub trait Backend: Send + Sync {
    fn browsers(&self) -> Vec<Browser>;
    /// Is a process with this name (case-insensitive, `.exe` ignored) running?
    async fn running(&self, process: &str) -> bool;
    async fn open(&self, what: &Open) -> Result<(), String>;
}
pub fn default_backend() -> Arc<dyn Backend> { Arc::new(sys::Sys) }

#[derive(Debug, PartialEq)]
pub enum Request { Run { id: String, req: Option<String> } }

/// Phone payload `{"type":"command","command":"launch.run","id":"session","req":"7"}`. Extra fields are ignored.
pub fn parse_request(v: &Value) -> Option<Request> {
    if v["type"] != "command" || v["command"] != "launch.run" { return None }
    let id = v["id"].as_str()?.to_string();
    Some(Request::Run { id, req: v["req"].as_str().map(Into::into) })
}

pub struct Engine {
    path: Option<PathBuf>,
    cfg: Mutex<Config>,
    backend: Arc<dyn Backend>,
    last: Mutex<HashMap<String, Instant>>,
    changed: watch::Sender<u64>,
}

impl Engine {
    /// Load `launch.json` (defaults when missing or unreadable) next to the other app data.
    pub fn open(path: PathBuf, backend: Arc<dyn Backend>) -> Arc<Self> {
        let cfg = std::fs::read(&path).ok().and_then(|b| serde_json::from_slice(&b).ok()).unwrap_or_default();
        Arc::new(Self { path: Some(path), cfg: Mutex::new(cfg), backend, last: Default::default(), changed: watch::channel(0).0 })
    }
    /// In-memory only (tests, `--mock`).
    pub fn memory(cfg: Config, backend: Arc<dyn Backend>) -> Arc<Self> {
        Arc::new(Self { path: None, cfg: Mutex::new(cfg), backend, last: Default::default(), changed: watch::channel(0).0 })
    }
    pub fn config(&self) -> Config { self.cfg.lock().unwrap().clone() }
    pub fn browsers(&self) -> Vec<Browser> { self.backend.browsers() }
    pub fn subscribe(&self) -> watch::Receiver<u64> { self.changed.subscribe() }

    /// Validate-then-store a change made in the desktop UI. Nothing invalid is ever saved.
    pub fn update(&self, f: impl FnOnce(&mut Config) -> Result<(), String>) -> Result<(), String> {
        let mut g = self.cfg.lock().unwrap();
        let mut next = g.clone();
        f(&mut next)?;
        check(&next)?;
        if let Some(p) = &self.path {
            let tmp = p.with_extension("tmp");
            let b = serde_json::to_vec_pretty(&next).map_err(|e| e.to_string())?;
            std::fs::write(&tmp, b).and_then(|_| std::fs::rename(&tmp, p)).map_err(|e| e.to_string())?;
        }
        *g = next;
        drop(g);
        self.changed.send_modify(|n| *n += 1);
        Ok(())
    }
    pub fn set_browser(&self, id: Option<String>) -> Result<(), String> {
        if let Some(i) = &id { if !self.browsers().iter().any(|b| &b.id == i) { return Err("Unknown browser".into()) } }
        self.update(|c| { c.browser = id; Ok(()) })
    }
    pub fn set_jam(&self, url: Option<String>) -> Result<(), String> {
        let url = match url.map(|u| u.trim().to_string()).filter(|u| !u.is_empty()) { Some(u) => Some(spotify_url(&u)?), None => None };
        self.update(|c| { c.jam_url = url; Ok(()) })
    }

    /// Add a program launcher chosen in the desktop UI. The id is derived from the name.
    pub fn add_exe(&self, name: &str, path: &str) -> Result<(), String> {
        let id: String = name.to_ascii_lowercase().chars().map(|c| if c.is_ascii_alphanumeric() { c } else { '-' }).collect::<String>().trim_matches('-').chars().take(32).collect();
        let l = Launcher { id, name: name.trim().into(), icon: "app".into(), target: Target::Exe { path: path.trim().into(), args: vec![] }, process: std::path::Path::new(path.trim()).file_name().and_then(|f| f.to_str()).filter(|f| valid_process(f)).map(Into::into) };
        self.update(|c| { c.launchers.push(l); Ok(()) })
    }
    /// Remove a launcher everywhere (also from presets).
    pub fn remove(&self, id: &str) -> Result<(), String> {
        self.update(|c| { c.launchers.retain(|l| l.id != id); for p in &mut c.presets { p.launchers.retain(|i| i != id) } Ok(()) })
    }
    /// Put a launcher in (or take it out of) a preset, keeping the order of the others.
    pub fn set_in_preset(&self, preset: &str, launcher: &str, on: bool) -> Result<(), String> {
        self.update(|c| {
            let p = c.presets.iter_mut().find(|p| p.id == preset).ok_or("Unknown preset")?;
            p.launchers.retain(|i| i != launcher);
            if on { p.launchers.push(launcher.into()) }
            Ok(())
        })
    }

    /// What the phone may show: ids, names, icons. No paths, no URLs.
    pub fn catalog(&self) -> Value {
        let c = self.config();
        let jam = c.jam_url.is_some();
        let item = |id: &str, name: &str, icon: &str| json!({"id":id,"name":name,"icon":icon});
        let mut launchers: Vec<Value> = c.launchers.iter().map(|l| item(&l.id, &l.name, &l.icon)).collect();
        if jam { launchers.push(item(JAM_ID, "Spotify Jam", "jam")) }
        let presets: Vec<Value> = c.presets.iter().map(|p| json!({"id":p.id,"name":p.name,"icon":p.icon,"items":p.launchers.iter().filter(|i| c.launchers.iter().any(|l| &l.id == *i) || (*i == JAM_ID && jam)).collect::<Vec<_>>()})).collect();
        json!({"type":"catalog","presets":presets,"launchers":launchers})
    }

    /// Ordered launcher ids behind `id`, or None when it is neither a preset nor a launcher.
    fn expand(&self, id: &str) -> Option<Vec<String>> {
        let c = self.cfg.lock().unwrap();
        let known = |i: &str| (i == JAM_ID && c.jam_url.is_some()) || c.launchers.iter().any(|l| l.id == i);
        if let Some(p) = c.presets.iter().find(|p| p.id == id) { return Some(p.launchers.iter().filter(|i| known(i)).cloned().collect()) }
        known(id).then(|| vec![id.to_string()])
    }

    fn resolve(&self, id: &str) -> Result<(String, Open, Option<String>), String> {
        let c = self.config();
        if id == JAM_ID {
            let u = c.jam_url.ok_or("No Jam link set on the PC")?;
            return Ok(("Spotify Jam".into(), Open::Uri(spotify_url(&u)?), None));
        }
        let l = c.launchers.iter().find(|l| l.id == id).ok_or("unknown launcher")?;
        let open = match &l.target {
            Target::Exe { path, args } => Open::Exe { path: path.clone(), args: args.clone() },
            Target::Uri { uri } => Open::Uri(uri.clone()),
            Target::Browser { browser, url } => match browser.as_ref().or(c.browser.as_ref()) {
                Some(b) => match self.browsers().into_iter().find(|x| &x.id == b) {
                    Some(browser) => Open::Browser { browser, url: url.clone() },
                    None => return Err("The chosen browser is no longer installed".into()),
                },
                None => Open::Uri(url.clone().ok_or("No page set for the default browser")?),
            },
        };
        Ok((l.name.clone(), open, l.process.clone()))
    }

    /// Run `id` (preset or launcher), reporting `progress` per item and a final `result` to the phone.
    pub async fn run(&self, id: &str, req: Option<String>, to: &mpsc::Sender<Value>) {
        let res = |ok: bool, code: Option<&str>| json!({"type":"result","req":req,"id":id,"ok":ok,"code":code});
        let Some(items) = self.expand(id) else {
            tracing::warn!("launch: rejected unknown id {:?}", id.chars().take(40).collect::<String>());
            let _ = to.send(res(false, Some("unknown-id"))).await;
            return;
        };
        let too_fast = {
            let mut last = self.last.lock().unwrap();
            let now = Instant::now();
            let fast = last.get(id).is_some_and(|t| now.duration_since(*t) < DEBOUNCE);
            if !fast { last.insert(id.to_string(), now); }
            fast
        };
        if too_fast {
            tracing::info!("launch: {id} debounced");
            let _ = to.send(res(false, Some("too-fast"))).await;
            return;
        }
        tracing::info!("launch: run {id} -> {items:?}");
        let mut all_ok = true;
        for item in items {
            let prog = |state: &str, err: Option<&str>| json!({"type":"progress","req":req,"id":id,"item":item,"state":state,"error":err});
            let _ = to.send(prog("launching", None)).await;
            let outcome = match self.resolve(&item) {
                Err(e) => Err(e),
                Ok((name, open, process)) => {
                    let skip = match (&open, &process) { (Open::Exe { .. } | Open::Uri(_), Some(p)) if item != JAM_ID => self.backend.running(p).await, _ => false };
                    // URI launchers (discord://, spotify:) are still opened when running: that is what raises the existing window.
                    if skip && matches!(open, Open::Exe { .. }) { tracing::info!("launch: {name} already running"); Ok("already-running") }
                    else { self.backend.open(&open).await.map(|_| { tracing::info!("launch: opened {name}"); "launched" }) }
                }
            };
            match outcome {
                Ok(state) => { let _ = to.send(prog(state, None)).await; }
                Err(e) => { all_ok = false; tracing::warn!("launch: {item} failed: {e}"); let _ = to.send(prog("failed", Some(&e))).await; }
            }
        }
        let _ = to.send(res(all_ok, (!all_ok).then_some("failed"))).await;
    }
}

fn check(c: &Config) -> Result<(), String> {
    let mut seen = std::collections::HashSet::new();
    for l in &c.launchers {
        if !valid_id(&l.id) || l.id == JAM_ID || !seen.insert(l.id.clone()) { return Err(format!("Bad or duplicate id {:?}", l.id)) }
        if l.name.trim().is_empty() || l.name.len() > 40 { return Err("Name must be 1-40 characters".into()) }
        if l.process.as_deref().is_some_and(|p| !valid_process(p)) { return Err("Bad process name".into()) }
        match &l.target {
            Target::Exe { path, args } => if !valid_exe_path(path) || args.iter().any(|a| a.chars().any(|c| c.is_control())) { return Err("Program path must be absolute".into()) },
            Target::Uri { uri } => if !valid_uri(uri) { return Err("Only discord:, spotify: and http(s) links are allowed".into()) },
            Target::Browser { url, .. } => if url.as_deref().is_some_and(|u| !valid_uri(u) || !u.to_ascii_lowercase().starts_with("http")) { return Err("Browser page must be an http(s) link".into()) },
        }
    }
    for p in &c.presets {
        if !valid_id(&p.id) || p.id == JAM_ID || c.launchers.iter().any(|l| l.id == p.id) { return Err(format!("Bad or clashing preset id {:?}", p.id)) }
        if p.launchers.iter().any(|i| i != JAM_ID && !c.launchers.iter().any(|l| &l.id == i)) { return Err("Preset names a launcher that does not exist".into()) }
    }
    if let Some(j) = &c.jam_url { spotify_url(j)?; }
    Ok(())
}

/// One phone: send the catalog (again when the PC settings change), run what it asks for.
pub async fn run_session(engine: Arc<Engine>, mut from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
    let mut changed = engine.subscribe();
    if to_phone.send(engine.catalog()).await.is_err() { return }
    loop {
        tokio::select! {
            m = from_phone.recv() => match m {
                None => return,
                Some(v) => match parse_request(&v) {
                    Some(Request::Run { id, req }) => { let (e, t) = (engine.clone(), to_phone.clone()); tokio::spawn(async move { e.run(&id, req, &t).await }); }
                    None => tracing::debug!("launch: ignoring {v}"),
                },
            },
            c = changed.changed() => { if c.is_err() || to_phone.send(engine.catalog()).await.is_err() { return } }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use mock::Mock;

    fn setup() -> (Arc<Engine>, Arc<Mock>) {
        let m = Mock::new();
        (Engine::memory(Config::default(), m.clone()), m)
    }
    async fn collect(e: &Engine, id: &str) -> Vec<Value> {
        let (tx, mut rx) = mpsc::channel(32);
        e.run(id, Some("1".into()), &tx).await;
        drop(tx);
        let mut v = vec![];
        while let Some(m) = rx.recv().await { v.push(m) }
        v
    }

    #[test]
    fn parses_requests() {
        assert_eq!(parse_request(&json!({"type":"command","command":"launch.run","id":"session","req":"3"})), Some(Request::Run { id: "session".into(), req: Some("3".into()) }));
        // a path or command field is never read
        assert_eq!(parse_request(&json!({"type":"command","command":"launch.run","id":"x","path":"C:\\evil.exe"})), Some(Request::Run { id: "x".into(), req: None }));
        assert_eq!(parse_request(&json!({"type":"command","command":"launch.run"})), None);
        assert_eq!(parse_request(&json!({"type":"command","command":"launch.run","id":5})), None);
        assert_eq!(parse_request(&json!({"type":"command","command":"media.next"})), None);
    }

    #[tokio::test]
    async fn unknown_ids_and_paths_are_rejected_without_launching() {
        let (e, m) = setup();
        for evil in ["C:\\Windows\\System32\\calc.exe", "/bin/sh", "cmd /c calc", "https://evil.com", "spotify:", "jam", "../x", ""] {
            let r = collect(&e, evil).await;
            assert_eq!(r.len(), 1, "{evil}");
            assert_eq!((r[0]["ok"].clone(), r[0]["code"].clone()), (json!(false), json!("unknown-id")), "{evil}");
        }
        assert!(m.opened().is_empty());
    }

    #[tokio::test]
    async fn preset_runs_its_items_in_order_with_progress() {
        let (e, m) = setup();
        e.update(|c| { c.browser = None; Ok(()) }).unwrap();
        let r = collect(&e, "session").await;
        let states: Vec<_> = r.iter().filter(|x| x["type"] == "progress").map(|x| (x["item"].as_str().unwrap().to_string(), x["state"].as_str().unwrap().to_string())).collect();
        assert_eq!(states, [("discord","launching"),("discord","launched"),("browser","launching"),("browser","launched"),("spotify","launching"),("spotify","launched")].map(|(a,b)|(a.to_string(),b.to_string())));
        assert_eq!(r.last().unwrap()["ok"], true);
        assert_eq!(m.opened(), ["uri:discord://", "uri:https://www.google.com", "uri:spotify:"]);
    }

    #[tokio::test]
    async fn debounce_failure_and_running_skip() {
        let (e, m) = setup();
        assert_eq!(collect(&e, "discord").await.last().unwrap()["ok"], true);
        assert_eq!(collect(&e, "discord").await[0]["code"], "too-fast");
        assert_eq!(m.opened().len(), 1);
        m.fail("spotify");
        let r = collect(&e, "spotify").await;
        assert_eq!(r.last().unwrap()["ok"], false);
        assert!(r.iter().any(|x| x["state"] == "failed"));
        // an Exe launcher whose process is running is not started twice
        e.update(|c| { c.launchers.push(Launcher { id: "app".into(), name: "App".into(), icon: "app".into(), target: Target::Exe { path: "/usr/bin/app".into(), args: vec![] }, process: Some("Thing.exe".into()) }); Ok(()) }).unwrap();
        m.set_running("thing");
        let r = collect(&e, "app").await;
        assert!(r.iter().any(|x| x["state"] == "already-running") && m.opened().len() == 1);
    }

    #[tokio::test]
    async fn jam_needs_a_valid_link_and_is_hidden_until_set() {
        let (e, m) = setup();
        assert!(e.catalog()["launchers"].as_array().unwrap().iter().all(|l| l["id"] != "jam"));
        assert_eq!(collect(&e, "jam").await[0]["code"], "unknown-id");
        assert!(e.set_jam(Some("https://evil.com/x".into())).is_err());
        assert!(e.set_jam(Some("file:///C:/a.exe".into())).is_err());
        e.set_jam(Some(" https://open.spotify.com/socialsession/abc?si=1 ".into())).unwrap();
        e.update(|c| { c.presets[0].launchers.push("jam".into()); Ok(()) }).unwrap();
        let cat = e.catalog();
        assert!(cat["launchers"].as_array().unwrap().iter().any(|l| l["id"] == "jam"));
        assert!(!cat.to_string().contains("open.spotify.com"), "catalog must not leak links");
        let r = collect(&e, "jam").await;
        assert_eq!(r.last().unwrap()["ok"], true);
        assert_eq!(m.opened(), ["uri:https://open.spotify.com/socialsession/abc?si=1"]);
        e.set_jam(None).unwrap();
        assert_eq!(collect(&e, "jam").await[0]["code"], "unknown-id");
    }

    #[test]
    fn config_edits_are_validated_and_persisted() {
        let dir = tempfile::tempdir().unwrap();
        let p = dir.path().join("launch.json");
        let e = Engine::open(p.clone(), Mock::new());
        let add = |path: &str| { let path = path.to_string(); move |c: &mut Config| { c.launchers.push(Launcher { id: "x".into(), name: "X".into(), icon: "app".into(), target: Target::Exe { path, args: vec![] }, process: None }); Ok(()) } };
        assert!(e.update(add("calc.exe")).is_err());
        assert!(e.update(|c| { c.launchers.push(Launcher { id: "u".into(), name: "U".into(), icon: "link".into(), target: Target::Uri { uri: "file:///x".into() }, process: None }); Ok(()) }).is_err());
        assert!(e.update(|c| { c.presets[0].launchers.push("nope".into()); Ok(()) }).is_err());
        assert!(e.set_browser(Some("not-a-browser".into())).is_err());
        e.add_exe("My Tool!", "C:\\Apps\\x.exe").unwrap();
        assert!(e.add_exe("My Tool!", "C:\\Apps\\y.exe").is_err(), "duplicate id");
        e.set_in_preset("session", "my-tool", true).unwrap();
        assert_eq!(e.config().presets[0].launchers.last().unwrap(), "my-tool");
        e.remove("my-tool").unwrap();
        assert!(!e.config().presets[0].launchers.iter().any(|i| i == "my-tool"));
        e.update(add("C:\\Apps\\x.exe")).unwrap();
        assert_eq!(Engine::open(p, Mock::new()).config().launchers.len(), 4);
    }

    #[tokio::test]
    async fn session_sends_catalog_then_runs_commands() {
        let (e, m) = setup();
        let (tx, rx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(32);
        tokio::spawn(run_session(e, rx, otx));
        assert_eq!(orx.recv().await.unwrap()["type"], "catalog");
        tx.send(json!({"type":"command","command":"launch.run","id":"spotify","req":"9"})).await.unwrap();
        let r = loop { let v = tokio::time::timeout(Duration::from_secs(3), orx.recv()).await.unwrap().unwrap(); if v["type"] == "result" { break v } };
        assert_eq!((r["req"].as_str(), r["ok"].as_bool()), (Some("9"), Some(true)));
        assert_eq!(m.opened(), ["uri:spotify:"]);
    }
}
