//! Read-only League of Legends watcher. Talks to the local League Client API (LCU, 127.0.0.1,
//! credentials from the client's own `lockfile`) and READS the gameflow phase and ready-check state.
//! The single write it can do is accept/decline of a PENDING ready check, only when the phone user
//! taps the button (`League::answer`); never automatic, never queues or changes anything else.
//! Riot calls the LCU "not officially supported for use with third party applications": see
//! .claude/knowledge/riot.md.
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

pub struct League(watch::Sender<Snapshot>, std::sync::Mutex<Option<Lockfile>>);

impl League {
    /// Start watching. `dirs` = candidate League install folders (see `candidate_dirs`).
    pub fn start(dirs: Vec<PathBuf>) -> std::sync::Arc<Self> {
        let me = std::sync::Arc::new(Self(watch::channel(Snapshot::default()).0, Default::default()));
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
    /// Accept (true) or decline (false) the ready check. Only called for a phone tap, and only while
    /// the ready check is pending: phase ReadyCheck, state InProgress, not yet answered. There is no
    /// automatic path to this function.
    pub async fn answer(&self, accept: bool) -> Result<(), &'static str> {
        let s = self.snapshot();
        let pending = s.running && s.phase == Phase::ReadyCheck && s.ready.as_ref().is_some_and(|r| r.state == "InProgress" && r.response == "None");
        if !pending {
            return Err("not-pending");
        }
        let lf = self.1.lock().unwrap().clone().ok_or("not-running")?;
        match lcu::answer_ready_check(&lf, accept).await {
            Ok(true) => Ok(()),
            _ => Err("failed"),
        }
    }
    fn set(&self, s: Snapshot) {
        self.0.send_if_modified(|c| if *c != s { *c = s; true } else { false });
    }

    async fn run(&self, dirs: Vec<PathBuf>) {
        loop {
            if let Some(lf) = dirs.iter().find_map(|d| Lockfile::read(&d.join("lockfile"))) {
                *self.1.lock().unwrap() = Some(lf.clone());
                // Ends when the client closes or errors; then we fall back to "not running" and retry.
                if let Err(e) = lcu::watch(&lf, |s| self.set(s)).await {
                    tracing::debug!("league: LCU session ended: {e}");
                }
            }
            *self.1.lock().unwrap() = None;
            self.set(Snapshot::default());
            tokio::time::sleep(Duration::from_secs(3)).await;
        }
    }
}

fn state_msg(s: &Snapshot) -> Value {
    let ready = s.ready.as_ref().map(|r| json!({"state":r.state,"timer":r.timer,"response":r.response}));
    json!({"type":"state","running":s.running,"phase":s.phase.as_str(),"ready":ready})
}

/// Phone payload `{"type":"command","command":"match.accept"|"match.decline"}`; anything else is ignored.
fn parse_answer(v: &Value) -> Option<bool> {
    if v["type"] != "command" { return None }
    match v["command"].as_str()? { "match.accept" => Some(true), "match.decline" => Some(false), _ => None }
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
                m = from_phone.recv() => match m {
                    None => return, // phone gone
                    // The only way anything is ever sent to the client: an explicit tap on the phone.
                    Some(v) => if let Some(accept) = parse_answer(&v) {
                        let r = match l.answer(accept).await { Ok(()) => json!({"ok":true}), Err(code) => json!({"ok":false,"code":code}) };
                        let cmd = if accept { "match.accept" } else { "match.decline" };
                        let mut r = r; r["type"] = "result".into(); r["command"] = cmd.into();
                        if to_phone.send(r).await.is_err() { return }
                    },
                },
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

    #[tokio::test]
    async fn answers_only_on_a_phone_tap_and_only_while_pending() {
        let dir = std::env::temp_dir().join(format!("kon-league-ans-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        let lcu = mock::Lcu::start(&dir).await;
        let l = League::start(vec![dir.clone()]);
        let mut rx = l.watch();
        let (tx, prx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(32);
        tokio::spawn(run_session(l.clone(), prx, otx));
        until(&mut rx, |s| s.running).await;

        // the mock itself, like the real client, refuses to answer outside a ready check
        let lf = Lockfile::read(&dir.join("lockfile")).unwrap();
        assert!(!lcu::answer_ready_check(&lf, true).await.unwrap());
        // and our guard stops it before it gets there
        assert_eq!(l.answer(true).await, Err("not-pending"));
        tx.send(json!({"type":"command","command":"match.accept"})).await.unwrap();
        let r = loop { let m = orx.recv().await.unwrap(); if m["type"] == "result" { break m } };
        assert_eq!((r["ok"].clone(), r["code"].clone()), (json!(false), json!("not-pending")));

        // a whole queue -> ready check -> game with no phone command: nothing is ever answered
        lcu.set_phase("Matchmaking");
        lcu.set_ready_check("InProgress", 9.0, "None");
        lcu.set_phase("ReadyCheck");
        until(&mut rx, |s| s.phase == Phase::ReadyCheck && s.ready.is_some()).await;
        tx.send(json!({"type":"command","command":"sound.press"})).await.unwrap(); // other commands are ignored
        tx.send(json!({"type":"state","command":"match.accept"})).await.unwrap(); // not a command
        tokio::time::sleep(Duration::from_millis(300)).await;
        assert_eq!(lcu.answers(), (0, 0));

        // the tap
        tx.send(json!({"type":"command","command":"match.accept"})).await.unwrap();
        let r = loop { let m = orx.recv().await.unwrap(); if m["type"] == "result" && m["ok"] == true { break m } };
        assert_eq!(r["command"], "match.accept");
        assert_eq!(lcu.answers(), (1, 0));
        until(&mut rx, |s| s.ready.as_ref().is_some_and(|r| r.response == "Accepted")).await;
        // already answered: a second tap (or decline) does nothing
        assert_eq!(l.answer(true).await, Err("not-pending"));
        assert_eq!(l.answer(false).await, Err("not-pending"));
        assert_eq!(lcu.answers(), (1, 0));

        // decline works on the next ready check
        lcu.set_phase("Matchmaking");
        lcu.set_ready_check("InProgress", 9.0, "None");
        lcu.set_phase("ReadyCheck");
        until(&mut rx, |s| s.ready.as_ref().is_some_and(|r| r.response == "None")).await;
        assert_eq!(l.answer(false).await, Ok(()));
        assert_eq!(lcu.answers(), (1, 1));
        std::fs::remove_dir_all(&dir).ok();
    }
}
