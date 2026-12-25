//! The companion's connection(s) to SoundDeck. One upstream WS per phone session: SoundDeck then
//! releases that phone's held presses itself when the phone drops, and every phone gets its own
//! `welcome` snapshot. The token never leaves this file's callers.
use crate::{Discovery, Source, Status};
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Value};
use std::{
    sync::{atomic::{AtomicUsize, Ordering}, Arc},
    time::Duration,
};
use tokio::{net::TcpStream, sync::{mpsc, watch}, time::{sleep, timeout}};
use tokio_tungstenite::{tungstenite::{protocol::WebSocketConfig, Message}, MaybeTlsStream, WebSocketStream};

pub const CLIENT_NAME: &str = "Companion App";
const SD_MAX_MSG: usize = 64 * 1024;
type Ws = WebSocketStream<MaybeTlsStream<TcpStream>>;

pub struct SoundDeck {
    source: Source,
    version: String,
    status: watch::Sender<Status>,
    sessions: AtomicUsize,
}

impl SoundDeck {
    pub fn new(source: Source, version: &str) -> Arc<Self> {
        let me = Arc::new(Self { source, version: version.into(), status: watch::channel(Status::NotRunning).0, sessions: 0.into() });
        let bg = me.clone();
        tokio::spawn(async move { bg.probe_loop().await });
        me
    }
    pub fn status(&self) -> Status {
        *self.status.borrow()
    }
    pub fn watch(&self) -> watch::Receiver<Status> {
        self.status.subscribe()
    }
    fn set(&self, s: Status) {
        self.status.send_if_modified(|c| std::mem::replace(c, s) != s);
    }

    /// While no phone is attached, learn the status without a hello (a hello would show up as a
    /// flickering "Companion App" client in SoundDeck): file says enabled + port accepts TCP.
    async fn probe_loop(self: Arc<Self>) {
        loop {
            if self.sessions.load(Ordering::Relaxed) == 0 {
                let s = match self.source.read() {
                    None => Status::NotRunning,
                    Some(d) if !d.enabled => Status::Disabled,
                    Some(d) => match timeout(Duration::from_secs(2), TcpStream::connect(("127.0.0.1", d.port))).await {
                        Ok(Ok(_)) => Status::Connected,
                        _ => Status::NotRunning,
                    },
                };
                self.set(s);
            }
            sleep(Duration::from_secs(3)).await;
        }
    }

    async fn connect(&self, d: &Discovery) -> Result<(Ws, Value), String> {
        let cfg = WebSocketConfig::default().max_message_size(Some(16 << 20)).max_frame_size(Some(16 << 20));
        let (mut ws, _) = timeout(Duration::from_secs(3), tokio_tungstenite::connect_async_with_config(d.url(), Some(cfg), false))
            .await
            .map_err(|_| "connect timeout")?
            .map_err(|e| e.to_string())?;
        let hello = json!({"type":"hello","protocol":1,"token":d.token,"client":{"name":CLIENT_NAME,"version":self.version}});
        ws.send(Message::text(hello.to_string())).await.map_err(|e| e.to_string())?;
        loop {
            let m = timeout(Duration::from_secs(5), ws.next()).await.map_err(|_| "no welcome")?.ok_or("closed")?.map_err(|e| e.to_string())?;
            if let Message::Text(t) = m {
                let v: Value = serde_json::from_str(&t).map_err(|e| e.to_string())?;
                return match v["type"].as_str() {
                    Some("welcome") => Ok((ws, v)),
                    _ => Err(format!("rejected: {}", v["code"])),
                };
            }
        }
    }

    /// Attach one phone. `from_phone`: SoundDeck API messages (envelope already stripped).
    /// `to_phone`: `welcome`/`result`/`event` messages as SoundDeck sent them. Ends when
    /// `from_phone` closes. Reconnects with backoff; a fresh `welcome` follows each reconnect.
    pub async fn run_session(self: Arc<Self>, mut from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
        self.sessions.fetch_add(1, Ordering::Relaxed);
        let mut backoff = Duration::from_millis(500);
        'outer: loop {
            let d = self.source.read();
            let conn = match &d {
                None => Err(Status::NotRunning),
                Some(d) if !d.enabled => Err(Status::Disabled),
                Some(d) => match self.connect(d).await {
                    Ok(c) => Ok(c),
                    Err(e) => {
                        tracing::debug!("sounddeck connect failed: {e}");
                        Err(Status::NotRunning)
                    }
                },
            };
            match conn {
                Err(s) => {
                    self.set(s);
                    // wait out the backoff but keep answering the phone's commands
                    let wake = sleep(backoff);
                    tokio::pin!(wake);
                    loop {
                        tokio::select! {
                            _ = &mut wake => break,
                            m = from_phone.recv() => match m {
                                None => break 'outer,
                                Some(m) => if to_phone.send(unavailable(&m)).await.is_err() { break 'outer },
                            },
                        }
                    }
                    backoff = (backoff * 2).min(Duration::from_secs(5));
                }
                Ok((mut ws, welcome)) => {
                    backoff = Duration::from_millis(500);
                    self.set(Status::Connected);
                    if to_phone.send(welcome).await.is_err() {
                        break;
                    }
                    loop {
                        tokio::select! {
                            m = from_phone.recv() => match m {
                                None => { let _ = ws.close(None).await; break 'outer }
                                Some(m) => {
                                    let t = m.to_string();
                                    if t.len() > SD_MAX_MSG {
                                        if to_phone.send(result_err(&m, "payload-too-large")).await.is_err() { break 'outer }
                                    } else if ws.send(Message::text(t)).await.is_err() { break }
                                }
                            },
                            m = ws.next() => match m {
                                Some(Ok(Message::Text(t))) => if let Ok(v) = serde_json::from_str(&t) {
                                    if to_phone.send(v).await.is_err() { break 'outer }
                                },
                                Some(Ok(Message::Ping(_) | Message::Pong(_))) => {}
                                _ => break,
                            },
                        }
                    }
                    self.set(Status::NotRunning); // reconnect loop / probe will correct it
                }
            }
        }
        self.sessions.fetch_sub(1, Ordering::Relaxed);
    }
}

fn result_err(cmd: &Value, code: &str) -> Value {
    json!({"type":"result","id":cmd["id"],"ok":false,"code":code})
}
fn unavailable(cmd: &Value) -> Value {
    result_err(cmd, "unavailable")
}
