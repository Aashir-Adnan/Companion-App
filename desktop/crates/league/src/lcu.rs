//! Minimal LCU client: lockfile parsing, HTTP GET and the event WebSocket over loopback.
use crate::Snapshot;
use base64::{engine::general_purpose::STANDARD, Engine};
use futures_util::{SinkExt, StreamExt};
use serde_json::Value;
use std::{path::Path, sync::Arc, time::Duration};
use tokio::{io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt}, net::TcpStream, time::timeout};
use tokio_tungstenite::tungstenite::{client::IntoClientRequest, Message};

const PHASE_URI: &str = "/lol-gameflow/v1/gameflow-phase";
const READY_URI: &str = "/lol-matchmaking/v1/ready-check";
pub(crate) const READY_ACCEPT: &str = "/lol-matchmaking/v1/ready-check/accept";
pub(crate) const READY_DECLINE: &str = "/lol-matchmaking/v1/ready-check/decline";

/// `name:pid:port:password:protocol`, written by the League client while it runs.
#[derive(Clone, Debug, PartialEq)]
pub struct Lockfile {
    pub port: u16,
    pub password: String,
    pub https: bool,
}
impl Lockfile {
    pub fn parse(s: &str) -> Option<Self> {
        let p: Vec<&str> = s.trim().split(':').collect();
        if p.len() != 5 || p[3].is_empty() {
            return None;
        }
        Some(Self { port: p[2].parse().ok().filter(|p| *p != 0)?, password: p[3].into(), https: p[4] != "http" })
    }
    pub fn read(path: &Path) -> Option<Self> {
        Self::parse(&std::fs::read_to_string(path).ok()?)
    }
    fn auth(&self) -> String {
        format!("Basic {}", STANDARD.encode(format!("riot:{}", self.password)))
    }
}

#[derive(Clone, Debug, Default, PartialEq)]
pub enum Phase {
    #[default]
    None,
    Lobby,
    Matchmaking,
    ReadyCheck,
    ChampSelect,
    GameStart,
    InProgress,
    Reconnect,
    WaitingForStats,
    PreEndOfGame,
    EndOfGame,
    Other(String),
}
impl Phase {
    pub fn parse(s: &str) -> Self {
        match s {
            "None" => Self::None,
            "Lobby" => Self::Lobby,
            "Matchmaking" => Self::Matchmaking,
            "ReadyCheck" => Self::ReadyCheck,
            "ChampSelect" => Self::ChampSelect,
            "GameStart" => Self::GameStart,
            "InProgress" => Self::InProgress,
            "Reconnect" => Self::Reconnect,
            "WaitingForStats" => Self::WaitingForStats,
            "PreEndOfGame" => Self::PreEndOfGame,
            "EndOfGame" => Self::EndOfGame,
            o => Self::Other(o.into()),
        }
    }
    pub fn as_str(&self) -> &str {
        match self {
            Self::None => "None",
            Self::Lobby => "Lobby",
            Self::Matchmaking => "Matchmaking",
            Self::ReadyCheck => "ReadyCheck",
            Self::ChampSelect => "ChampSelect",
            Self::GameStart => "GameStart",
            Self::InProgress => "InProgress",
            Self::Reconnect => "Reconnect",
            Self::WaitingForStats => "WaitingForStats",
            Self::PreEndOfGame => "PreEndOfGame",
            Self::EndOfGame => "EndOfGame",
            Self::Other(s) => s,
        }
    }
}

/// `/lol-matchmaking/v1/ready-check`: `state` InProgress|Invalid|..., `timer` seconds left,
/// `response` None|Accepted|Declined (what the PC player did; we only report it).
#[derive(Clone, Debug, PartialEq)]
pub struct Ready {
    pub state: String,
    pub timer: f64,
    pub response: String,
}
fn ready_from(v: &Value) -> Option<Ready> {
    Some(Ready { state: v["state"].as_str()?.into(), timer: v["timer"].as_f64().unwrap_or(0.0), response: v["playerResponse"].as_str().unwrap_or("None").into() })
}

trait Io: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> Io for T {}
type Stream = Box<dyn Io>;

/// Riot's client uses a self-signed cert (their root cert is published; we skip chain checks).
/// Only ever used for 127.0.0.1, and we only read non-secret game state over it.
#[derive(Debug)]
struct LoopbackOnly(Arc<rustls::crypto::CryptoProvider>);
impl rustls::client::danger::ServerCertVerifier for LoopbackOnly {
    fn verify_server_cert(&self, _: &rustls::pki_types::CertificateDer<'_>, _: &[rustls::pki_types::CertificateDer<'_>], _: &rustls::pki_types::ServerName<'_>, _: &[u8], _: rustls::pki_types::UnixTime) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        Ok(rustls::client::danger::ServerCertVerified::assertion())
    }
    fn verify_tls12_signature(&self, m: &[u8], c: &rustls::pki_types::CertificateDer<'_>, d: &rustls::DigitallySignedStruct) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls12_signature(m, c, d, &self.0.signature_verification_algorithms)
    }
    fn verify_tls13_signature(&self, m: &[u8], c: &rustls::pki_types::CertificateDer<'_>, d: &rustls::DigitallySignedStruct) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        rustls::crypto::verify_tls13_signature(m, c, d, &self.0.signature_verification_algorithms)
    }
    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        self.0.signature_verification_algorithms.supported_schemes()
    }
}

async fn open(lf: &Lockfile) -> Result<Stream, Box<dyn std::error::Error + Send + Sync>> {
    let tcp = timeout(Duration::from_secs(3), TcpStream::connect(("127.0.0.1", lf.port))).await??;
    if !lf.https {
        return Ok(Box::new(tcp)); // the mock LCU in tests
    }
    #[allow(deprecated)] // the PQ-capable provider is not needed for loopback
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let cfg = rustls::ClientConfig::builder_with_provider(provider.clone())
        .with_safe_default_protocol_versions()?
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(LoopbackOnly(provider)))
        .with_no_client_auth();
    let name = rustls::pki_types::ServerName::try_from("127.0.0.1")?;
    Ok(Box::new(timeout(Duration::from_secs(3), tokio_rustls::TlsConnector::from(Arc::new(cfg)).connect(name, tcp)).await??))
}

/// GET `path` as JSON. HTTP/1.0 + close, so the body is never chunked. None on any non-2xx.
async fn get(lf: &Lockfile, path: &str) -> Result<Option<Value>, Box<dyn std::error::Error + Send + Sync>> {
    request(lf, "GET", path).await.map(|r| r.1)
}

/// The only write the watcher ever does: answer the pending ready check, when the phone user tapped
/// Accept/Decline. `accept` false = decline. Returns whether the client said 2xx.
pub async fn answer_ready_check(lf: &Lockfile, accept: bool) -> Result<bool, Box<dyn std::error::Error + Send + Sync>> {
    Ok(request(lf, "POST", if accept { READY_ACCEPT } else { READY_DECLINE }).await?.0)
}

async fn request(lf: &Lockfile, method: &str, path: &str) -> Result<(bool, Option<Value>), Box<dyn std::error::Error + Send + Sync>> {
    let mut s = open(lf).await?;
    s.write_all(format!("{method} {path} HTTP/1.0\r\nContent-Length: 0\r\nHost: 127.0.0.1:{}\r\nAuthorization: {}\r\nAccept: application/json\r\n\r\n", lf.port, lf.auth()).as_bytes()).await?;
    let mut buf = Vec::new();
    timeout(Duration::from_secs(5), s.read_to_end(&mut buf)).await?.ok(); // TLS close without close_notify is fine
    let text = String::from_utf8_lossy(&buf);
    let (head, body) = text.split_once("\r\n\r\n").unwrap_or((&text, ""));
    let ok = head.lines().next().unwrap_or("").split_whitespace().nth(1).is_some_and(|c| c.starts_with('2'));
    Ok((ok, if ok { serde_json::from_str(body).ok() } else { None }))
}

/// Connect, subscribe, then read the current state (subscribe first so no change is missed) and
/// follow events. Returns when the client closes or errors; `set` gets every changed snapshot.
pub async fn watch(lf: &Lockfile, mut set: impl FnMut(Snapshot)) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let mut req = format!("ws://127.0.0.1:{}/", lf.port).into_client_request()?;
    req.headers_mut().insert("Authorization", lf.auth().parse()?);
    let (mut ws, _) = tokio_tungstenite::client_async(req, open(lf).await?).await?;
    for ev in ["lol-gameflow_v1_gameflow-phase", "lol-matchmaking_v1_ready-check"] {
        ws.send(Message::text(format!("[5,\"OnJsonApiEvent_{ev}\"]"))).await?;
    }
    let mut snap = Snapshot { running: true, ..Default::default() };
    if let Some(p) = get(lf, PHASE_URI).await?.as_ref().and_then(Value::as_str) {
        snap.phase = Phase::parse(p);
    }
    if snap.phase == Phase::ReadyCheck {
        snap.ready = get(lf, READY_URI).await?.as_ref().and_then(ready_from);
    }
    set(snap.clone());
    // Ready-check events can arrive before or after the phase event: keep the latest, show it only in ReadyCheck.
    let mut ready = snap.ready.clone();
    while let Some(m) = ws.next().await {
        let Message::Text(t) = m? else { continue };
        // `[8, "OnJsonApiEvent_...", {"data":..., "eventType":"Update", "uri":"..."}]`
        let Ok(Value::Array(a)) = serde_json::from_str::<Value>(&t) else { continue };
        let Some(ev) = a.get(2) else { continue };
        match ev["uri"].as_str() {
            Some(PHASE_URI) => {
                snap.phase = Phase::parse(ev["data"].as_str().unwrap_or("None"));
                if snap.phase == Phase::ReadyCheck && ready.is_none() {
                    ready = get(lf, READY_URI).await?.as_ref().and_then(ready_from);
                }
            }
            Some(READY_URI) => ready = ready_from(&ev["data"]),
            _ => continue,
        }
        snap.ready = if snap.phase == Phase::ReadyCheck { ready.clone() } else { None };
        set(snap.clone());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_lockfile() {
        let l = Lockfile::parse("LeagueClient:4242:53211:s3cr3t-pw:https\n").unwrap();
        assert_eq!((l.port, l.password.as_str(), l.https), (53211, "s3cr3t-pw", true));
        assert!(!Lockfile::parse("a:1:2:pw:http").unwrap().https);
        for bad in ["", "a:b:c", "a:1:xx:pw:https", "a:1:0:pw:https", "a:1:2::https", "a:1:2:pw:https:extra"] {
            assert!(Lockfile::parse(bad).is_none(), "{bad}");
        }
        assert_eq!(l.auth(), "Basic cmlvdDpzM2NyM3QtcHc=");
    }

    #[test]
    fn phases_round_trip() {
        for p in ["None", "Lobby", "Matchmaking", "ReadyCheck", "ChampSelect", "GameStart", "InProgress", "Reconnect", "WaitingForStats", "PreEndOfGame", "EndOfGame", "TerminatedInError"] {
            assert_eq!(Phase::parse(p).as_str(), p);
        }
    }
}
