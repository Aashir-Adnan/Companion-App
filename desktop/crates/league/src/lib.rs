//! Read-only League of Legends watcher. Talks to the local League Client API (LCU, 127.0.0.1,
//! credentials from the client's own `lockfile`) and only READS the gameflow phase and ready-check
//! state. It never accepts, declines, queues or changes anything. Riot calls the LCU "not
//! officially supported for use with third party applications": see .claude/knowledge/riot.md.
use std::{path::PathBuf, time::Duration};
use serde_json::{json, Value};
use tokio::sync::{mpsc, watch};

mod lcu;
pub mod mock;
pub use lcu::{Lockfile, Phase, Ready};

/// What the phone is told. `running:false` = League client not open: a normal state, not an error.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Snapshot {
    pub running: bool,
    pub phase: Phase,
    pub ready: Option<Ready>,
}

pub struct League(watch::Sender<Snapshot>);

impl League {
    /// Start watching. `dirs` = candidate League install folders (see `candidate_dirs`).
    pub fn start(dirs: Vec<PathBuf>) -> std::sync::Arc<Self> {
        let me = std::sync::Arc::new(Self(watch::channel(Snapshot::default()).0));
        let bg = me.clone();
        tokio::spawn(async move { bg.run(dirs).await });
        me
    }
    pub fn snapshot(&self) -> Snapshot {
        self.0.borrow().clone()
    }
    pub fn watch(&self) -> watch::Receiver<Snapshot> {
        self.0.subscribe()
    }
    fn set(&self, s: Snapshot) {
        self.0.send_if_modified(|c| if *c != s { *c = s; true } else { false });
    }

    async fn run(&self, dirs: Vec<PathBuf>) {
        loop {
            if let Some(lf) = dirs.iter().find_map(|d| Lockfile::read(&d.join("lockfile"))) {
                // Ends when the client closes or errors; then we fall back to "not running" and retry.
                if let Err(e) = lcu::watch(&lf, |s| self.set(s)).await {
                    tracing::debug!("league: LCU session ended: {e}");
                }
            }
            self.set(Snapshot::default());
            tokio::time::sleep(Duration::from_secs(3)).await;
        }
    }
}

fn state_msg(s: &Snapshot) -> Value {
    let ready = s.ready.as_ref().map(|r| json!({"state":r.state,"timer":r.timer,"response":r.response}));
    json!({"type":"state","running":s.running,"phase":s.phase.as_str(),"ready":ready})
}

/// One phone: the current state at once, then every change. Read-only: phone messages are ignored.
pub async fn run_session(l: std::sync::Arc<League>, mut from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
    let mut rx = l.watch();
    loop {
        let m = state_msg(&rx.borrow_and_update());
        if to_phone.send(m).await.is_err() { return }
        loop {
            tokio::select! {
                c = rx.changed() => if c.is_err() { return } else { break },
                m = from_phone.recv() => if m.is_none() { return }, // phone gone
            }
        }
    }
}

/// Folders where a running League client keeps its `lockfile`. `LEAGUE_DIR` overrides (any install
/// path); otherwise Riot's default `Riot Games\League of Legends` on common drives.
/// shortcut: no process/registry lookup, an install elsewhere needs LEAGUE_DIR; add a process scan if users hit it.
pub fn candidate_dirs() -> Vec<PathBuf> {
    if let Some(d) = std::env::var_os("LEAGUE_DIR") {
        return vec![PathBuf::from(d)];
    }
    let mut v: Vec<PathBuf> = ["C", "D", "E", "F"].iter().map(|d| PathBuf::from(format!("{d}:\\Riot Games\\League of Legends"))).collect();
    v.push(PathBuf::from("/Applications/League of Legends.app/Contents/LoL"));
    v
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn until(rx: &mut watch::Receiver<Snapshot>, f: impl Fn(&Snapshot) -> bool) -> Snapshot {
        tokio::time::timeout(Duration::from_secs(10), async {
            loop {
                if f(&rx.borrow_and_update()) { return rx.borrow().clone() }
                rx.changed().await.unwrap();
            }
        })
        .await
        .unwrap_or_else(|_| panic!("timed out; last {:?}", rx.borrow()))
    }

    #[tokio::test]
    async fn follows_phases_reconnects_and_reports_not_running() {
        let dir = std::env::temp_dir().join(format!("kon-league-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        // no lockfile: honest "not running"
        assert_eq!(l.snapshot(), Snapshot::default());

        let lcu = mock::Lcu::start(&dir).await;
        until(&mut rx, |s| s.running && s.phase == Phase::None).await;
        lcu.set_phase("Matchmaking");
        until(&mut rx, |s| s.phase == Phase::Matchmaking).await;
        lcu.set_ready_check("InProgress", 8.0, "None");
        lcu.set_phase("ReadyCheck");
        let s = until(&mut rx, |s| s.phase == Phase::ReadyCheck && s.ready.is_some()).await;
        assert_eq!(s.ready, Some(Ready { state: "InProgress".into(), timer: 8.0, response: "None".into() }));
        lcu.set_phase("ChampSelect");
        let s = until(&mut rx, |s| s.phase == Phase::ChampSelect).await;
        assert!(s.ready.is_none());

        // client closes: not running; a new client (new port/password) is picked up again
        lcu.stop();
        until(&mut rx, |s| !s.running).await;
        let lcu2 = mock::Lcu::start(&dir).await;
        lcu2.set_phase("InProgress");
        until(&mut rx, |s| s.running && s.phase == Phase::InProgress).await;
        std::fs::remove_dir_all(&dir).ok();
    }
}
