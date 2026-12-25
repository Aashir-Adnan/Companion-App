//! "media" module: what is playing on the PC (title, artist, cover, play state) plus transport
//! controls and system volume. Windows reads the system media controls (SMTC), so Spotify, browsers
//! and any other player work with no login. Other OSes report "unavailable".
use async_trait::async_trait;
use serde_json::{json, Value};
use std::{sync::Arc, time::Duration};
use tokio::sync::mpsc;

pub mod mock;
#[cfg(target_os = "windows")]
mod windows_backend;

/// Longest side of the cover we send. Keeps a JPEG around 5-10 KB.
pub const COVER_PX: u32 = 160;

#[derive(Clone, Debug, Default, PartialEq)]
pub struct Snapshot {
    /// A media session exists (something is, or was just, playing).
    pub available: bool,
    pub playing: bool,
    pub title: String,
    pub artist: String,
    /// System volume 0..=1.
    pub volume: f32,
    /// Downscaled JPEG. Backends cache it per track.
    pub cover: Option<Arc<Vec<u8>>>,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Cmd {
    Toggle,
    Play,
    Pause,
    Next,
    Prev,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Request {
    Cmd(Cmd),
    Volume(f32),
}

#[async_trait]
pub trait Backend: Send + Sync {
    /// False when this OS cannot provide media info at all (module status "unavailable").
    fn supported(&self) -> bool;
    async fn snapshot(&self) -> Snapshot;
    async fn command(&self, c: Cmd);
    async fn set_volume(&self, v: f32);
}

/// The backend for this OS.
pub fn default_backend() -> Arc<dyn Backend> {
    #[cfg(target_os = "windows")]
    return Arc::new(windows_backend::Smtc::default());
    #[cfg(not(target_os = "windows"))]
    return Arc::new(Unavailable);
}

pub struct Unavailable;
#[async_trait]
impl Backend for Unavailable {
    fn supported(&self) -> bool {
        false
    }
    async fn snapshot(&self) -> Snapshot {
        Snapshot::default()
    }
    async fn command(&self, _: Cmd) {}
    async fn set_volume(&self, _: f32) {}
}

/// Phone payload `{"type":"command","command":"media.toggle|play|pause|next|prev|volume","value":0..1}`.
pub fn parse_request(v: &Value) -> Option<Request> {
    if v["type"] != "command" {
        return None;
    }
    Some(match v["command"].as_str()? {
        "media.toggle" => Request::Cmd(Cmd::Toggle),
        "media.play" => Request::Cmd(Cmd::Play),
        "media.pause" => Request::Cmd(Cmd::Pause),
        "media.next" => Request::Cmd(Cmd::Next),
        "media.prev" => Request::Cmd(Cmd::Prev),
        "media.volume" => {
            let x = v["value"].as_f64()?;
            if !x.is_finite() {
                return None;
            }
            Request::Volume(x.clamp(0.0, 1.0) as f32)
        }
        _ => return None,
    })
}

/// FNV-1a over the cover bytes: a stable id so the phone can cache and the PC sends each cover once.
pub fn cover_id(bytes: &[u8]) -> String {
    let mut h: u64 = 0xcbf29ce484222325;
    for b in bytes {
        h ^= *b as u64;
        h = h.wrapping_mul(0x100000001b3);
    }
    format!("{h:016x}")
}

/// Decode any image, shrink so the longest side is `max` px, re-encode as JPEG. None if not an image.
pub fn downscale_jpeg(raw: &[u8], max: u32) -> Option<Vec<u8>> {
    let img = image::load_from_memory(raw).ok()?;
    let img = if img.width().max(img.height()) > max { img.thumbnail(max, max) } else { img };
    let mut out = Vec::new();
    image::codecs::jpeg::JpegEncoder::new_with_quality(&mut out, 72).encode_image(&image::DynamicImage::ImageRgb8(img.to_rgb8())).ok()?;
    Some(out)
}

fn state_msg(s: &Snapshot, cover: Option<&str>) -> Value {
    json!({"type":"state","available":s.available,"playing":s.playing,"title":s.title,"artist":s.artist,"volume":s.volume,"coverId":cover})
}

/// One phone: push `state` when it changes and `cover` once per new cover, apply its commands.
pub async fn run_session(backend: Arc<dyn Backend>, mut from_phone: mpsc::Receiver<Value>, to_phone: mpsc::Sender<Value>) {
    let mut tick = tokio::time::interval(Duration::from_millis(1000));
    tick.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
    let (mut last_state, mut last_cover): (Option<Value>, Option<String>) = (None, None);
    loop {
        let mut poll_now = false;
        tokio::select! {
            _ = tick.tick() => poll_now = true,
            req = from_phone.recv() => match req {
                None => return, // phone gone
                Some(v) => match parse_request(&v) {
                    Some(Request::Cmd(c)) => { backend.command(c).await; poll_now = true }
                    Some(Request::Volume(x)) => { backend.set_volume(x).await; poll_now = true }
                    None => tracing::debug!("media: ignoring {v}"),
                },
            },
        }
        if !poll_now { continue }
        let s = backend.snapshot().await;
        let id = s.cover.as_ref().map(|c| cover_id(c));
        let st = state_msg(&s, id.as_deref());
        if last_state.as_ref() != Some(&st) {
            // cover first, so the phone has it by the time the state naming it arrives
            if let (Some(id), Some(c)) = (&id, &s.cover) {
                if last_cover.as_ref() != Some(id) {
                    let m = json!({"type":"cover","coverId":id,"mime":"image/jpeg","data":protocol::b64(c)});
                    if to_phone.send(m).await.is_err() { return }
                    last_cover = Some(id.clone());
                }
            }
            if to_phone.send(st.clone()).await.is_err() { return }
            last_state = Some(st);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    async fn next(o: &mut mpsc::Receiver<Value>, ty: &str) -> Value {
        tokio::time::timeout(Duration::from_secs(3), async { loop { let v = o.recv().await.unwrap(); if v["type"] == ty { return v } } }).await.unwrap()
    }

    #[test]
    fn parses_requests() {
        assert_eq!(parse_request(&json!({"type":"command","command":"media.next"})), Some(Request::Cmd(Cmd::Next)));
        assert_eq!(parse_request(&json!({"type":"command","command":"media.volume","value":1.7})), Some(Request::Volume(1.0)));
        assert_eq!(parse_request(&json!({"type":"command","command":"media.volume"})), None);
        assert_eq!(parse_request(&json!({"type":"command","command":"sound.press"})), None);
        assert_eq!(parse_request(&json!({"type":"state"})), None);
    }

    #[test]
    fn cover_is_shrunk_to_small_jpeg() {
        let mut png = Vec::new();
        let img = image::RgbImage::from_fn(600, 400, |x, y| image::Rgb([(x % 256) as u8, (y % 256) as u8, 90]));
        image::DynamicImage::ImageRgb8(img).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
        let jpg = downscale_jpeg(&png, COVER_PX).unwrap();
        let back = image::load_from_memory(&jpg).unwrap();
        assert_eq!((back.width(), back.height()), (160, 107));
        assert!(jpg.len() < 20_000 && png.len() > jpg.len());
        assert!(downscale_jpeg(b"not an image", COVER_PX).is_none());
        assert_eq!(cover_id(&jpg), cover_id(&jpg));
        assert_ne!(cover_id(&jpg), cover_id(&png));
    }

    #[tokio::test]
    async fn session_sends_cover_once_per_track_and_applies_commands() {
        let (m, state) = mock::Mock::new();
        let (tx, rx) = mpsc::channel(8);
        let (otx, mut orx) = mpsc::channel(32);
        tokio::spawn(run_session(m.clone(), rx, otx));
        let c = next(&mut orx, "cover").await;
        assert_eq!(c["mime"], "image/jpeg");
        let s = next(&mut orx, "state").await;
        assert_eq!((s["title"].as_str(), s["playing"].as_bool(), s["coverId"].clone()), (Some("Neon Tides"), Some(true), c["coverId"].clone()));
        tx.send(json!({"type":"command","command":"media.pause"})).await.unwrap();
        assert_eq!(next(&mut orx, "state").await["playing"], false);
        tx.send(json!({"type":"command","command":"media.next"})).await.unwrap();
        let c2 = next(&mut orx, "cover").await;
        assert_ne!(c2["coverId"], c["coverId"]);
        assert_eq!(next(&mut orx, "state").await["title"], "Paper Lanterns");
        tx.send(json!({"type":"command","command":"media.volume","value":0.25})).await.unwrap();
        assert_eq!(next(&mut orx, "state").await["volume"], 0.25);
        assert_eq!(state.lock().unwrap().volume, 0.25);
    }
}
