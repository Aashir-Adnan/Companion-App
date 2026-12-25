//! Phone <-> companion wire protocol v1 (docs/protocol.md): framing, envelope, core handshake.
use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use hmac::{Hmac, Mac};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::Sha256;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

pub const VERSION: u32 = 1;
pub const MAX_FRAME: usize = 1 << 20;
/// RFCOMM service UUID shared with the Android app.
pub const SERVICE_UUID: &str = "8f1d2a40-5c3b-4e7a-9a10-0c0a11ab0001";

#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("io: {0}")]
    Io(#[from] std::io::Error),
    #[error("frame too large ({0} bytes)")]
    TooLarge(usize),
    #[error("invalid json: {0}")]
    Json(#[from] serde_json::Error),
    #[error("handshake failed")]
    Auth,
}
pub type Result<T> = std::result::Result<T, Error>;

pub async fn write_frame<W: AsyncWrite + Unpin>(w: &mut W, msg: &Value) -> Result<()> {
    let body = serde_json::to_vec(msg)?;
    if body.len() > MAX_FRAME {
        return Err(Error::TooLarge(body.len()));
    }
    let mut buf = Vec::with_capacity(4 + body.len());
    buf.extend_from_slice(&(body.len() as u32).to_be_bytes());
    buf.extend_from_slice(&body);
    w.write_all(&buf).await?; // one write: frames never interleave
    w.flush().await?;
    Ok(())
}

pub async fn read_frame<R: AsyncRead + Unpin>(r: &mut R) -> Result<Value> {
    let mut len = [0u8; 4];
    r.read_exact(&mut len).await?;
    let len = u32::from_be_bytes(len) as usize;
    if len > MAX_FRAME {
        return Err(Error::TooLarge(len));
    }
    let mut body = vec![0u8; len];
    r.read_exact(&mut body).await?;
    Ok(serde_json::from_slice(&body)?)
}

/// Content of the pairing QR.
#[derive(Serialize, Deserialize, Debug, Clone, PartialEq)]
pub struct PairingPayload {
    pub v: u32,
    pub name: String,
    pub bt: String,
    pub secret: String,
}

pub fn b64(b: &[u8]) -> String {
    B64.encode(b)
}
pub fn unb64(s: &str) -> Option<Vec<u8>> {
    B64.decode(s).ok()
}
pub fn new_secret() -> String {
    b64(&rand::random::<[u8; 32]>())
}

/// HMAC-SHA256(secret, msg), base64url.
pub fn mac(secret: &[u8], msg: &[u8]) -> String {
    let mut m = Hmac::<Sha256>::new_from_slice(secret).expect("any key length");
    m.update(msg);
    b64(&m.finalize().into_bytes())
}
fn mac_ok(secret: &[u8], msg: &[u8], got: &str) -> bool {
    let Some(got) = unb64(got) else { return false };
    let mut m = Hmac::<Sha256>::new_from_slice(secret).expect("any key length");
    m.update(msg);
    m.verify_slice(&got).is_ok() // constant time
}

/// Wrap a module payload (an API message object) in the envelope: adds `v` and `module`.
pub fn wrap(module: &str, mut payload: Value) -> Value {
    if let Some(o) = payload.as_object_mut() {
        o.insert("v".into(), json!(VERSION));
        o.insert("module".into(), json!(module));
    }
    payload
}
/// Split an envelope into (module, payload without `v`/`module`). Module is "" if missing.
pub fn unwrap(mut msg: Value) -> (String, Value) {
    let module = msg.get("module").and_then(Value::as_str).unwrap_or("").to_string();
    if let Some(o) = msg.as_object_mut() {
        o.remove("v");
        o.remove("module");
    }
    (module, msg)
}

fn field<'a>(m: &'a Value, k: &str) -> Option<&'a str> {
    m.get(k).and_then(Value::as_str)
}
fn is_core(m: &Value, ty: &str) -> bool {
    field(m, "module") == Some("core") && field(m, "type") == Some(ty)
}

/// Companion side, steps 1-2: send challenge, verify the phone's `auth` against every known
/// secret. Returns the matching index and the `mac` for `ready`. The caller builds and sends
/// `ready` (it knows module status). No detail is leaked on failure: the caller just closes.
pub async fn server_auth<S: AsyncRead + AsyncWrite + Unpin>(io: &mut S, secrets: &[Vec<u8>]) -> Result<(usize, String)> {
    let nonce = b64(&rand::random::<[u8; 16]>());
    write_frame(io, &json!({"v":VERSION,"module":"core","type":"challenge","nonce":nonce})).await?;
    let m = read_frame(io).await?;
    if !is_core(&m, "auth") {
        return Err(Error::Auth);
    }
    let (Some(pn), Some(pm)) = (field(&m, "nonce"), field(&m, "mac")) else { return Err(Error::Auth) };
    let idx = secrets.iter().position(|s| mac_ok(s, nonce.as_bytes(), pm)).ok_or(Error::Auth)?;
    Ok((idx, mac(&secrets[idx], pn.as_bytes())))
}

pub fn ready_msg(mac: &str, modules: &[&str], status: Value, companion_version: &str) -> Value {
    let mut m = json!({"v":VERSION,"module":"core","type":"ready","mac":mac,"modules":modules,"companionVersion":companion_version});
    m.as_object_mut().unwrap().extend(status.as_object().cloned().unwrap_or_default());
    m
}

/// Phone side (reference implementation; used by tests and the dev fake phone). Returns `ready`.
pub async fn client_handshake<S: AsyncRead + AsyncWrite + Unpin>(io: &mut S, secret: &[u8]) -> Result<Value> {
    let c = read_frame(io).await?;
    if !is_core(&c, "challenge") {
        return Err(Error::Auth);
    }
    let cn = field(&c, "nonce").ok_or(Error::Auth)?;
    let pn = b64(&rand::random::<[u8; 16]>());
    write_frame(io, &json!({"v":VERSION,"module":"core","type":"auth","nonce":pn,"mac":mac(secret, cn.as_bytes())})).await?;
    let r = read_frame(io).await?;
    if !is_core(&r, "ready") || !mac_ok(secret, pn.as_bytes(), field(&r, "mac").unwrap_or("")) {
        return Err(Error::Auth);
    }
    Ok(r)
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::duplex;

    #[tokio::test]
    async fn frame_roundtrip_and_limits() {
        let (mut a, mut b) = duplex(1 << 16);
        write_frame(&mut a, &json!({"x":1})).await.unwrap();
        assert_eq!(read_frame(&mut b).await.unwrap(), json!({"x":1}));
        // oversized length prefix is rejected before allocating
        a.write_all(&((MAX_FRAME as u32 + 1).to_be_bytes())).await.unwrap();
        assert!(matches!(read_frame(&mut b).await, Err(Error::TooLarge(_))));
        let big = json!({"s":"a".repeat(MAX_FRAME)});
        assert!(matches!(write_frame(&mut a, &big).await, Err(Error::TooLarge(_))));
    }

    async fn run(server_secrets: Vec<Vec<u8>>, phone_secret: Vec<u8>) -> (Result<(usize, String)>, Result<Value>) {
        let (mut s, mut p) = duplex(1 << 16);
        let srv = tokio::spawn(async move {
            let r = server_auth(&mut s, &server_secrets).await;
            if let Ok((_, m)) = &r {
                write_frame(&mut s, &ready_msg(m, &["sounddeck"], json!({"sounddeck":{"status":"connected"}}), "0.1.0")).await.unwrap();
            }
            r
        });
        let cli = client_handshake(&mut p, &phone_secret).await;
        (srv.await.unwrap(), cli)
    }

    #[tokio::test]
    async fn handshake_ok_and_picks_right_secret() {
        let (s1, s2) = (vec![1u8; 32], vec![2u8; 32]);
        let (srv, cli) = run(vec![s1, s2.clone()], s2).await;
        assert_eq!(srv.unwrap().0, 1);
        assert_eq!(cli.unwrap()["sounddeck"]["status"], "connected");
    }

    #[tokio::test]
    async fn wrong_secret_rejected() {
        let (srv, cli) = run(vec![vec![1u8; 32]], vec![9u8; 32]).await;
        assert!(matches!(srv, Err(Error::Auth)));
        assert!(cli.is_err());
    }

    #[tokio::test]
    async fn phone_rejects_forged_ready() {
        let (mut s, mut p) = duplex(1 << 16);
        let fake = tokio::spawn(async move {
            write_frame(&mut s, &json!({"module":"core","type":"challenge","nonce":"AAAA"})).await.unwrap();
            let _ = read_frame(&mut s).await;
            write_frame(&mut s, &json!({"module":"core","type":"ready","mac":mac(b"other", b"x")})).await.unwrap();
        });
        assert!(matches!(client_handshake(&mut p, b"secret").await, Err(Error::Auth)));
        fake.await.unwrap();
    }

    #[test]
    fn envelope_roundtrip() {
        let w = wrap("sounddeck", json!({"type":"command","id":"1"}));
        assert_eq!(w["v"], 1);
        let (m, p) = unwrap(w);
        assert_eq!((m.as_str(), p), ("sounddeck", json!({"type":"command","id":"1"})));
    }
}
