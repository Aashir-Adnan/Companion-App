//! A fake League client for tests and `--mock`: writes a `lockfile`, serves the two GET endpoints
//! and the event WebSocket on loopback (plain `http` protocol, so no certificate is needed).
use futures_util::{SinkExt, StreamExt};
use std::{path::{Path, PathBuf}, sync::{Arc, Mutex}};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream}, sync::{broadcast, watch}};
use tokio_tungstenite::tungstenite::Message;

#[derive(Default)]
struct State {
    phase: String,
    ready: Option<(String, f64, String)>, // ready-check state, timer, playerResponse
    accepts: u32,
    declines: u32,
}
fn ready_json(r: &(String, f64, String)) -> String {
    format!(r#"{{"state":"{}","timer":{},"playerResponse":"{}"}}"#, r.0, r.1, r.2)
}
pub struct Lcu {
    state: Arc<Mutex<State>>,
    ev: broadcast::Sender<String>,
    stop: watch::Sender<bool>,
    lockfile: PathBuf,
}
const PW: &str = "mock-pw";

impl Lcu {
    pub async fn start(dir: &Path) -> Arc<Self> {
        let l = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = l.local_addr().unwrap().port();
        let lockfile = dir.join("lockfile");
        std::fs::write(&lockfile, format!("LeagueClient:1:{port}:{PW}:http")).unwrap();
        let me = Arc::new(Self { state: Arc::new(Mutex::new(State { phase: "None".into(), ready: None, accepts: 0, declines: 0 })), ev: broadcast::channel(64).0, stop: watch::channel(false).0, lockfile });
        let bg = me.clone();
        tokio::spawn(async move {
            let mut stop = bg.stop.subscribe();
            loop {
                tokio::select! {
                    Ok((s, _)) = l.accept() => { tokio::spawn(bg.clone().conn(s)); }
                    _ = stop.changed() => return,
                }
            }
        });
        me
    }
    pub fn set_phase(&self, p: &str) {
        self.state.lock().unwrap().phase = p.into();
        let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-gameflow_v1_gameflow-phase",{{"data":"{p}","eventType":"Update","uri":"/lol-gameflow/v1/gameflow-phase"}}]"#));
    }
    pub fn set_ready_check(&self, state: &str, timer: f64, response: &str) {
        let j = ready_json(&(state.into(), timer, response.into()));
        self.state.lock().unwrap().ready = Some((state.into(), timer, response.into()));
        let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-matchmaking_v1_ready-check",{{"data":{j},"eventType":"Update","uri":"/lol-matchmaking/v1/ready-check"}}]"#));
    }
    /// How many accept / decline calls the "client" honoured.
    pub fn answers(&self) -> (u32, u32) {
        let s = self.state.lock().unwrap();
        (s.accepts, s.declines)
    }
    /// Demo for `--mock`: walk a full queue -> game -> end cycle forever.
    pub fn demo(self: &Arc<Self>) {
        let me = self.clone();
        tokio::spawn(async move {
            let mut stop = me.stop.subscribe();
            loop {
                for (p, secs) in [("None", 6), ("Lobby", 3), ("Matchmaking", 6), ("ReadyCheck", 8), ("ChampSelect", 8), ("InProgress", 10), ("EndOfGame", 4)] {
                    if p == "ReadyCheck" { me.set_ready_check("InProgress", 8.0, "None") }
                    me.set_phase(p);
                    tokio::select! { _ = tokio::time::sleep(std::time::Duration::from_secs(secs)) => {}, _ = stop.changed() => return }
                }
            }
        });
    }
    /// Client "exits": sockets close, lockfile removed.
    pub fn stop(&self) {
        self.stop.send_replace(true);
        let _ = std::fs::remove_file(&self.lockfile);
    }

    async fn conn(self: Arc<Self>, mut s: TcpStream) {
        // read the request head without consuming it (a WebSocket upgrade needs it intact)
        let mut head = vec![0u8; 4096];
        let n = loop {
            let n = match s.peek(&mut head).await { Ok(n) if n > 0 => n, _ => return };
            if head[..n].windows(4).any(|w| w == b"\r\n\r\n") { break n }
            tokio::time::sleep(std::time::Duration::from_millis(5)).await;
        };
        let text = String::from_utf8_lossy(&head[..n]).to_string();
        let want = format!("authorization: basic {}", base64::Engine::encode(&base64::engine::general_purpose::STANDARD, format!("riot:{PW}")).to_lowercase());
        if !text.to_lowercase().contains(&want) {
            let _ = s.read(&mut head).await;
            let _ = s.write_all(b"HTTP/1.0 401 Unauthorized\r\n\r\n").await;
            return;
        }
        if text.to_lowercase().contains("upgrade: websocket") {
            let Ok(mut ws) = tokio_tungstenite::accept_async(s).await else { return };
            let (mut rx, mut stop) = (self.ev.subscribe(), self.stop.subscribe());
            loop {
                tokio::select! {
                    m = ws.next() => if !matches!(m, Some(Ok(_))) { return },
                    Ok(e) = rx.recv() => if ws.send(Message::text(e)).await.is_err() { return },
                    _ = stop.changed() => { let _ = ws.close(None).await; return }
                }
            }
        }
        let _ = s.read(&mut head).await;
        let path = text.split_whitespace().nth(1).unwrap_or("");
        let body = {
            let st = self.state.lock().unwrap();
            match path {
                "/lol-gameflow/v1/gameflow-phase" => Some(format!("\"{}\"", st.phase)),
                "/lol-matchmaking/v1/ready-check" => st.ready.as_ref().map(ready_json),
                _ => None,
            }
        };
        if text.starts_with("POST ") {
            // like the real client: only a pending ready check can be answered, else 409
            let accept = path == "/lol-matchmaking/v1/ready-check/accept";
            let ok = (accept || path == "/lol-matchmaking/v1/ready-check/decline") && {
                let mut st = self.state.lock().unwrap();
                let pending = st.phase == "ReadyCheck" && st.ready.as_ref().is_some_and(|r| r.0 == "InProgress" && r.2 == "None");
                if pending {
                    if accept { st.accepts += 1 } else { st.declines += 1 }
                    let r = st.ready.as_mut().unwrap();
                    r.2 = if accept { "Accepted" } else { "Declined" }.into();
                    let j = ready_json(r);
                    let _ = self.ev.send(format!(r#"[8,"OnJsonApiEvent_lol-matchmaking_v1_ready-check",{{"data":{j},"eventType":"Update","uri":"/lol-matchmaking/v1/ready-check"}}]"#));
                }
                pending
            };
            let _ = s.write_all(if ok { "HTTP/1.0 204 No Content\r\n\r\n" } else { "HTTP/1.0 409 Conflict\r\n\r\n" }.as_bytes()).await;
            return;
        }
        let resp = match body {
            Some(b) => format!("HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n{b}"),
            None => "HTTP/1.0 404 Not Found\r\n\r\n".into(),
        };
        let _ = s.write_all(resp.as_bytes()).await;
    }
}
