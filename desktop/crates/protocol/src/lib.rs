//! Phone <-> companion wire protocol v2 (docs/protocol.md): framing, envelope, core handshake,
//! and the v2 encrypted channel (HKDF-SHA256 keys, AES-256-GCM per frame, counter nonces).
use aes_gcm::{aead::{Aead, KeyInit, Payload}, Aes256Gcm, Nonce};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64, Engine};
use hmac::{Hmac, Mac};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha2::Sha256;
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};

/// Envelope/handshake version. v2 = encrypted channel available (docs/protocol.md).
pub const VERSION: u32 = 2;
/// Pairing QR format version. Stays 1: old phones refuse any other value, new fields are additive.
pub const QR_VERSION: u32 = 1;
/// The one AEAD suite offered in the v2 challenge.
pub const SUITE: &str = "aes256gcm";
/// DNS-SD service type the desktop advertises on the LAN (no secrets in the advert).
pub const MDNS_SERVICE: &str = "_kon._tcp.local.";
/// Preferred LAN port (SoundDeck uses 41730).
pub const LAN_PORT: u16 = 41731;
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
    #[error("frame failed its integrity check")]
    Crypto,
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
    /// v2: the desktop's LAN (Wi-Fi) TCP port. The phone finds the address by DNS-SD name (= `name`).
    #[serde(skip_serializing_if = "Option::is_none", default)]
    pub lan: Option<u16>,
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
    let mut m = <Hmac<Sha256> as Mac>::new_from_slice(secret).expect("any key length");
    m.update(msg);
    b64(&m.finalize().into_bytes())
}
fn mac_ok(secret: &[u8], msg: &[u8], got: &str) -> bool {
    let Some(got) = unb64(got) else { return false };
    let mut m = <Hmac<Sha256> as Mac>::new_from_slice(secret).expect("any key length");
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

#[cfg(test)]
impl Opener {
    fn clone_for_test(&self) -> Self {
        Opener { c: self.c.clone(), n: self.n }
    }
}

// ---- v2 encrypted channel -------------------------------------------------------------------

/// What the v2 `auth.mac` covers: suite + both nonces, so a v2 auth can't be replayed or downgraded.
fn auth_msg(cn: &str, pn: &str) -> Vec<u8> {
    format!("kon2-auth|{SUITE}|{cn}|{pn}").into_bytes()
}

/// One direction of the v2 channel: AES-256-GCM, nonce = 4 zero bytes + u64 BE frame counter,
/// AAD = the 4-byte length prefix. The receiver only accepts the next counter, so a replayed,
/// reordered, dropped or tampered frame fails to open and the connection closes.
/// No Debug/Clone on purpose: keys can't end up in a log line.
pub struct Sealer {
    c: Aes256Gcm,
    n: u64,
}
pub struct Opener {
    c: Aes256Gcm,
    n: u64,
}
fn nonce(n: u64) -> [u8; 12] {
    let mut b = [0u8; 12];
    b[4..].copy_from_slice(&n.to_be_bytes());
    b
}
impl Sealer {
    /// Returns the whole frame: length prefix + ciphertext||tag.
    pub fn seal(&mut self, plain: &[u8]) -> Result<Vec<u8>> {
        if plain.len() > MAX_FRAME {
            return Err(Error::TooLarge(plain.len()));
        }
        let aad = ((plain.len() + 16) as u32).to_be_bytes();
        let ct = self.c.encrypt(Nonce::from_slice(&nonce(self.n)), Payload { msg: plain, aad: &aad }).map_err(|_| Error::Crypto)?;
        self.n += 1;
        let mut out = Vec::with_capacity(4 + ct.len());
        out.extend_from_slice(&aad);
        out.extend_from_slice(&ct);
        Ok(out)
    }
}
impl Opener {
    pub fn open(&mut self, len: [u8; 4], ct: &[u8]) -> Result<Vec<u8>> {
        let p = self.c.decrypt(Nonce::from_slice(&nonce(self.n)), Payload { msg: ct, aad: &len }).map_err(|_| Error::Crypto)?;
        self.n += 1;
        Ok(p)
    }
}

/// HKDF-SHA256(ikm = pairing secret, salt = both nonces) -> (phone->pc key, pc->phone key).
fn channel_keys(secret: &[u8], cn: &str, pn: &str) -> (Aes256Gcm, Aes256Gcm) {
    let hk = hkdf::Hkdf::<Sha256>::new(Some(format!("kon2|{cn}|{pn}").as_bytes()), secret);
    let key = |info: &[u8]| {
        let mut k = [0u8; 32];
        hk.expand(info, &mut k).expect("32 bytes is a valid HKDF length");
        Aes256Gcm::new_from_slice(&k).expect("32-byte key")
    };
    (key(b"kon2 phone->pc"), key(b"kon2 pc->phone"))
}

/// Write one message, sealed when the connection is encrypted.
pub async fn write_msg<W: AsyncWrite + Unpin>(w: &mut W, msg: &Value, seal: Option<&mut Sealer>) -> Result<()> {
    let Some(seal) = seal else { return write_frame(w, msg).await };
    let buf = seal.seal(&serde_json::to_vec(msg)?)?;
    w.write_all(&buf).await?;
    w.flush().await?;
    Ok(())
}

/// Read one message, opened when the connection is encrypted. `Error::Crypto` = tampered/replayed/reordered.
pub async fn read_msg<R: AsyncRead + Unpin>(r: &mut R, open: Option<&mut Opener>) -> Result<Value> {
    let Some(open) = open else { return read_frame(r).await };
    let mut len = [0u8; 4];
    r.read_exact(&mut len).await?;
    let n = u32::from_be_bytes(len) as usize;
    if !(16..=MAX_FRAME + 16).contains(&n) {
        return Err(Error::TooLarge(n));
    }
    let mut body = vec![0u8; n];
    r.read_exact(&mut body).await?;
    Ok(serde_json::from_slice(&open.open(len, &body)?)?)
}

/// Result of the companion side of the handshake.
pub struct Accepted {
    /// index into the secrets that authenticated
    pub idx: usize,
    /// legacy (v1, Bluetooth only): the `mac` to put in the plaintext `ready`
    pub legacy_mac: Option<String>,
    /// v2: (seal pc->phone, open phone->pc). Everything after `auth`, `ready` included, goes through it.
    pub channel: Option<(Sealer, Opener)>,
}

/// Companion side, steps 1-2: send challenge (offering the v2 suite), verify the phone's `auth`
/// against every known secret. `require_secure` refuses the legacy v1 auth (every transport
/// except Bluetooth). The caller builds and sends `ready` (it knows module status). No detail is
/// leaked on failure: the caller just closes.
pub async fn server_auth<S: AsyncRead + AsyncWrite + Unpin>(io: &mut S, secrets: &[Vec<u8>], require_secure: bool) -> Result<Accepted> {
    let cn = b64(&rand::random::<[u8; 16]>());
    write_frame(io, &json!({"v":VERSION,"module":"core","type":"challenge","nonce":cn,"secure":[SUITE]})).await?;
    let m = read_frame(io).await?;
    if !is_core(&m, "auth") {
        return Err(Error::Auth);
    }
    let (Some(pn), Some(pm)) = (field(&m, "nonce"), field(&m, "mac")) else { return Err(Error::Auth) };
    match field(&m, "secure") {
        Some(SUITE) => {
            if unb64(pn).map_or(0, |n| n.len()) < 16 {
                return Err(Error::Auth);
            }
            let msg = auth_msg(&cn, pn);
            let idx = secrets.iter().position(|s| mac_ok(s, &msg, pm)).ok_or(Error::Auth)?;
            let (c2s, s2c) = channel_keys(&secrets[idx], &cn, pn);
            Ok(Accepted { idx, legacy_mac: None, channel: Some((Sealer { c: s2c, n: 0 }, Opener { c: c2s, n: 0 })) })
        }
        Some(_) => Err(Error::Auth),
        None if require_secure => Err(Error::Auth),
        None => {
            let idx = secrets.iter().position(|s| mac_ok(s, cn.as_bytes(), pm)).ok_or(Error::Auth)?;
            Ok(Accepted { idx, legacy_mac: Some(mac(&secrets[idx], pn.as_bytes())), channel: None })
        }
    }
}

/// `core.ready`. `mac` only in the legacy (v1) handshake; in v2 a ready that decrypts proves the companion.
/// `ack:true`: the companion acks phone commands that carry a `mid` and drops duplicates.
pub fn ready_msg(mac: Option<&str>, modules: &[&str], status: Value, companion_version: &str) -> Value {
    let mut m = json!({"v":VERSION,"module":"core","type":"ready","modules":modules,"companionVersion":companion_version,"ack":true});
    if let Some(mac) = mac {
        m["mac"] = json!(mac);
    }
    m.as_object_mut().unwrap().extend(status.as_object().cloned().unwrap_or_default());
    m
}

/// Phone side, v2 (reference implementation; used by tests and the dev fake phone). Refuses a
/// companion that does not offer the suite. Returns `ready` and the (seal, open) channel.
pub async fn client_handshake<S: AsyncRead + AsyncWrite + Unpin>(io: &mut S, secret: &[u8]) -> Result<(Value, Sealer, Opener)> {
    let c = read_frame(io).await?;
    if !is_core(&c, "challenge") || !c["secure"].as_array().is_some_and(|a| a.iter().any(|s| s == SUITE)) {
        return Err(Error::Auth);
    }
    let cn = field(&c, "nonce").ok_or(Error::Auth)?;
    let pn = b64(&rand::random::<[u8; 16]>());
    write_frame(io, &json!({"v":VERSION,"module":"core","type":"auth","nonce":pn,"secure":SUITE,"mac":mac(secret, &auth_msg(cn, &pn))})).await?;
    let (c2s, s2c) = channel_keys(secret, cn, &pn);
    let (seal, mut open) = (Sealer { c: c2s, n: 0 }, Opener { c: s2c, n: 0 });
    let r = read_msg(io, Some(&mut open)).await.map_err(|e| if matches!(e, Error::Crypto) { Error::Auth } else { e })?;
    if !is_core(&r, "ready") {
        return Err(Error::Auth);
    }
    Ok((r, seal, open))
}

/// Phone side, legacy v1 (what v0.4.x phones do). Tests only.
pub async fn client_handshake_legacy<S: AsyncRead + AsyncWrite + Unpin>(io: &mut S, secret: &[u8]) -> Result<Value> {
    let c = read_frame(io).await?;
    if !is_core(&c, "challenge") {
        return Err(Error::Auth);
    }
    let cn = field(&c, "nonce").ok_or(Error::Auth)?;
    let pn = b64(&rand::random::<[u8; 16]>());
    write_frame(io, &json!({"v":1,"module":"core","type":"auth","nonce":pn,"mac":mac(secret, cn.as_bytes())})).await?;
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

    /// Companion with `server_secrets` vs phone `phone_secret` over an in-memory pipe (v2 phone).
    async fn run(server_secrets: Vec<Vec<u8>>, phone_secret: Vec<u8>, require: bool) -> (Result<usize>, Result<(Value, Sealer, Opener)>) {
        let (mut s, mut p) = duplex(1 << 16);
        let srv = tokio::spawn(async move {
            match server_auth(&mut s, &server_secrets, require).await {
                Ok(Accepted { idx, channel: Some((mut seal, _)), .. }) => {
                    write_msg(&mut s, &ready_msg(None, &["sounddeck"], json!({"sounddeck":{"status":"connected"}}), "0.1.0"), Some(&mut seal)).await.unwrap();
                    Ok(idx)
                }
                Ok(_) => panic!("v2 phone got a legacy session"),
                Err(e) => Err(e), // drops `s`: the phone sees the close
            }
        });
        let cli = client_handshake(&mut p, &phone_secret).await;
        (srv.await.unwrap(), cli)
    }

    #[tokio::test]
    async fn handshake_ok_and_picks_right_secret() {
        let (s1, s2) = (vec![1u8; 32], vec![2u8; 32]);
        let (srv, cli) = run(vec![s1, s2.clone()], s2, true).await;
        assert_eq!(srv.unwrap(), 1);
        let (ready, ..) = cli.unwrap();
        assert_eq!(ready["sounddeck"]["status"], "connected");
        assert_eq!((ready["v"].clone(), ready["ack"].clone()), (json!(2), json!(true)));
        assert!(ready.get("mac").is_none());
    }

    #[tokio::test]
    async fn wrong_secret_rejected() {
        let (srv, cli) = run(vec![vec![1u8; 32]], vec![9u8; 32], true).await;
        assert!(matches!(srv, Err(Error::Auth)));
        assert!(cli.is_err());
    }

    /// A pair of channels as both ends would derive them.
    fn pair() -> ((Sealer, Opener), (Sealer, Opener)) {
        let (c2s, s2c) = channel_keys(&[5u8; 32], "cn", "pn");
        let (c2s2, s2c2) = channel_keys(&[5u8; 32], "cn", "pn");
        ((Sealer { c: c2s, n: 0 }, Opener { c: s2c, n: 0 }), (Sealer { c: s2c2, n: 0 }, Opener { c: c2s2, n: 0 }))
    }
    fn split(f: &[u8]) -> ([u8; 4], &[u8]) {
        (f[..4].try_into().unwrap(), &f[4..])
    }

    #[test]
    fn sealed_frames_roundtrip_and_directions_differ() {
        let ((mut ps, mut po), (mut cs, mut co)) = pair();
        let f = ps.seal(b"hello").unwrap();
        assert!(!f.windows(5).any(|w| w == b"hello"), "plaintext visible on the wire");
        let (l, b) = split(&f);
        assert_eq!(co.open(l, b).unwrap(), b"hello");
        // the same counter in the other direction uses another key: a reflected frame does not open
        let back = cs.seal(b"hello").unwrap();
        assert_ne!(back, f);
        let (l, b) = split(&f);
        assert!(matches!(po.open(l, b), Err(Error::Crypto)));
    }

    #[test]
    fn tampered_replayed_and_reordered_frames_rejected() {
        let ((mut ps, _), (_, mut co)) = pair();
        let f0 = ps.seal(b"zero").unwrap();
        let f1 = ps.seal(b"one").unwrap();
        // tampered: flip one ciphertext bit; also a tampered length prefix (it is AAD)
        let mut t = f0.clone();
        t[6] ^= 1;
        let (l, b) = split(&t);
        assert!(matches!(co.clone_for_test().open(l, b), Err(Error::Crypto)));
        let mut t = f0.clone();
        t[3] ^= 1;
        let (l, b) = split(&t);
        assert!(matches!(co.clone_for_test().open(l, b), Err(Error::Crypto)));
        // reordered: frame 1 before frame 0
        let (l, b) = split(&f1);
        assert!(matches!(co.clone_for_test().open(l, b), Err(Error::Crypto)));
        // in order works, then a replay of frame 0 fails
        let (l, b) = split(&f0);
        co.open(l, b).unwrap();
        let (l, b) = split(&f1);
        co.open(l, b).unwrap();
        let (l, b) = split(&f0);
        assert!(matches!(co.open(l, b), Err(Error::Crypto)));
    }

    #[tokio::test]
    async fn tampered_frame_on_the_wire_is_an_error() {
        let ((mut ps, _), (_, mut co)) = pair();
        let mut f = ps.seal(br#"{"a":1}"#).unwrap();
        f[10] ^= 0x80;
        let mut r = &f[..];
        assert!(matches!(read_msg(&mut r, Some(&mut co)).await, Err(Error::Crypto)));
    }

    /// Fixed vector shared with the Android test (CryptoTest.kt): same keys, nonce and bytes on both sides.
    #[test]
    fn interop_vector() {
        let (c2s, _) = channel_keys(&[1u8; 32], "AAAAAAAAAAAAAAAAAAAAAA", "BBBBBBBBBBBBBBBBBBBBBB");
        let mut s = Sealer { c: c2s, n: 0 };
        s.seal(b"x").unwrap();
        let f = s.seal(br#"{"a":1}"#).unwrap(); // counter 1
        let hex: String = f.iter().map(|b| format!("{b:02x}")).collect();
        assert_eq!(hex, INTEROP_HEX, "{hex}");
        assert_eq!(mac(&[1u8; 32], &auth_msg("AAAAAAAAAAAAAAAAAAAAAA", "BBBBBBBBBBBBBBBBBBBBBB")), INTEROP_MAC);
    }
    const INTEROP_HEX: &str = "0000001741fb9991f0cc208524a995b05c77af9e45c52f2b8a7e5a";
    const INTEROP_MAC: &str = "L47f5Pr3Ojl4KK9yc4AtfZSezxZETbgW2a6TpTBj-AQ";

    #[tokio::test]
    async fn legacy_auth_refused_when_secure_required_accepted_otherwise() {
        for require in [true, false] {
            let (mut s, mut p) = duplex(1 << 16);
            let secret = vec![3u8; 32];
            let srv = tokio::spawn({
                let secret = secret.clone();
                async move {
                    let r = server_auth(&mut s, &[secret], require).await;
                    if let Ok(Accepted { legacy_mac: Some(m), channel: None, .. }) = &r {
                        write_frame(&mut s, &ready_msg(Some(m), &[], json!({}), "x")).await.unwrap();
                    }
                    r.map(|a| a.channel.is_none())
                }
            });
            let cli = client_handshake_legacy(&mut p, &secret).await;
            let srv = srv.await.unwrap();
            if require {
                assert!(matches!(srv, Err(Error::Auth)) && cli.is_err(), "legacy accepted on a secure-only transport");
            } else {
                assert!(srv.unwrap() && cli.is_ok());
            }
        }
    }

    #[tokio::test]
    async fn unknown_suite_and_short_nonce_refused() {
        for auth in [json!({"module":"core","type":"auth","nonce":b64(&[0u8; 16]),"secure":"rot13","mac":"x"}), json!({"module":"core","type":"auth","nonce":"AA","secure":SUITE,"mac":"x"})] {
            let (mut s, mut p) = duplex(1 << 16);
            let srv = tokio::spawn(async move { server_auth(&mut s, &[vec![1u8; 32]], false).await.map(|_| ()) });
            read_frame(&mut p).await.unwrap();
            write_frame(&mut p, &auth).await.unwrap();
            assert!(matches!(srv.await.unwrap(), Err(Error::Auth)));
        }
    }

    #[tokio::test]
    async fn v2_phone_refuses_companion_without_encryption() {
        let (mut s, mut p) = duplex(1 << 16);
        tokio::spawn(async move { write_frame(&mut s, &json!({"module":"core","type":"challenge","nonce":"AAAA"})).await });
        assert!(matches!(client_handshake(&mut p, b"secret").await, Err(Error::Auth)));
    }

    #[tokio::test]
    async fn phone_rejects_forged_ready() {
        let (mut s, mut p) = duplex(1 << 16);
        let fake = tokio::spawn(async move {
            write_frame(&mut s, &json!({"module":"core","type":"challenge","nonce":"AAAA","secure":[SUITE]})).await.unwrap();
            let _ = read_frame(&mut s).await;
            write_frame(&mut s, &json!({"module":"core","type":"ready","mac":mac(b"other", b"x")})).await.unwrap();
        });
        assert!(matches!(client_handshake(&mut p, b"secret").await, Err(Error::Auth)));
        fake.await.unwrap();
    }

    #[test]
    fn envelope_roundtrip() {
        let w = wrap("sounddeck", json!({"type":"command","id":"1"}));
        assert_eq!(w["v"], 2);
        let (m, p) = unwrap(w);
        assert_eq!((m.as_str(), p), ("sounddeck", json!({"type":"command","id":"1"})));
    }
}
