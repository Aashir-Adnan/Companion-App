//! Windows: system media transport controls (SMTC) for track info and buttons, Core Audio for the
//! master volume. Prefers a Spotify session, else the system's current one. Blocking WinRT calls
//! run on the blocking pool. UNVERIFIED on real Windows (written and compile-checked on Linux).
use crate::{downscale_jpeg, Backend, Cmd, Snapshot, COVER_PX};
use async_trait::async_trait;
use std::sync::{Arc, Mutex};
use windows::{
    core::Result,
    Media::Control::{GlobalSystemMediaTransportControlsSession as Session, GlobalSystemMediaTransportControlsSessionManager as Manager, GlobalSystemMediaTransportControlsSessionPlaybackStatus as Status},
    Storage::Streams::DataReader,
    Win32::{
        Media::Audio::{eMultimedia, eRender, Endpoints::IAudioEndpointVolume, IMMDeviceEnumerator, MMDeviceEnumerator},
        System::Com::{CoCreateInstance, CoInitializeEx, CLSCTX_ALL, COINIT_MULTITHREADED},
    },
};

#[derive(Default)]
pub struct Smtc {
    /// (title, artist, cover) of the last track, so the thumbnail is decoded once per track.
    cache: Arc<Mutex<Option<(String, String, Option<Arc<Vec<u8>>>)>>>,
}

fn init() {
    // MTA on this pool thread; an error just means it was already initialised.
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
    }
}

fn session() -> Result<Option<Session>> {
    let mgr = Manager::RequestAsync()?.join()?;
    for s in mgr.GetSessions()? {
        if s.SourceAppUserModelId().map(|id| id.to_string().to_lowercase().contains("spotify")).unwrap_or(false) {
            return Ok(Some(s));
        }
    }
    Ok(mgr.GetCurrentSession().ok())
}

fn volume_ctl() -> Result<IAudioEndpointVolume> {
    unsafe {
        let en: IMMDeviceEnumerator = CoCreateInstance(&MMDeviceEnumerator, None, CLSCTX_ALL)?;
        let dev = en.GetDefaultAudioEndpoint(eRender, eMultimedia)?;
        dev.Activate::<IAudioEndpointVolume>(CLSCTX_ALL, None)
    }
}

fn read_cover(s: &Session) -> Option<Arc<Vec<u8>>> {
    let props = s.TryGetMediaPropertiesAsync().ok()?.join().ok()?;
    let stream = props.Thumbnail().ok()?.OpenReadAsync().ok()?.join().ok()?;
    let size = stream.Size().ok()? as u32;
    if size == 0 || size > 8 * 1024 * 1024 {
        return None;
    }
    let reader = DataReader::CreateDataReader(&stream).ok()?;
    reader.LoadAsync(size).ok()?.join().ok()?;
    let mut buf = vec![0u8; size as usize];
    reader.ReadBytes(&mut buf).ok()?;
    downscale_jpeg(&buf, COVER_PX).map(Arc::new)
}

fn snapshot(cache: &Mutex<Option<(String, String, Option<Arc<Vec<u8>>>)>>) -> Snapshot {
    init();
    let volume = volume_ctl().and_then(|v| unsafe { v.GetMasterVolumeLevelScalar() }).unwrap_or(0.0);
    let Ok(Some(s)) = session() else { return Snapshot { volume, ..Default::default() } };
    let props = match s.TryGetMediaPropertiesAsync().and_then(|p| p.join()) {
        Ok(p) => p,
        Err(_) => return Snapshot { volume, ..Default::default() },
    };
    let (title, artist) = (props.Title().map(|t| t.to_string()).unwrap_or_default(), props.Artist().map(|t| t.to_string()).unwrap_or_default());
    let playing = s.GetPlaybackInfo().and_then(|i| i.PlaybackStatus()).map(|p| p == Status::Playing).unwrap_or(false);
    let mut c = cache.lock().unwrap();
    // thumbnails often arrive a moment after the title: retry until we have one for this track
    let cover = match &*c {
        Some((t, a, cv)) if *t == title && *a == artist && cv.is_some() => cv.clone(),
        _ => {
            let cv = read_cover(&s);
            *c = Some((title.clone(), artist.clone(), cv.clone()));
            cv
        }
    };
    Snapshot { available: true, playing, title, artist, volume, cover }
}

#[async_trait]
impl Backend for Smtc {
    fn supported(&self) -> bool {
        true
    }
    async fn snapshot(&self) -> Snapshot {
        let cache = self.cache.clone();
        tokio::task::spawn_blocking(move || snapshot(&cache)).await.unwrap_or_default()
    }
    async fn command(&self, c: Cmd) {
        let _ = tokio::task::spawn_blocking(move || {
            init();
            if let Ok(Some(s)) = session() {
                let _ = match c {
                    Cmd::Toggle => s.TryTogglePlayPauseAsync(),
                    Cmd::Play => s.TryPlayAsync(),
                    Cmd::Pause => s.TryPauseAsync(),
                    Cmd::Next => s.TrySkipNextAsync(),
                    Cmd::Prev => s.TrySkipPreviousAsync(),
                }
                .and_then(|a| a.join());
            }
        })
        .await;
    }
    async fn set_volume(&self, v: f32) {
        let _ = tokio::task::spawn_blocking(move || {
            init();
            if let Ok(ctl) = volume_ctl() {
                let _ = unsafe { ctl.SetMasterVolumeLevelScalar(v, std::ptr::null()) };
            }
        })
        .await;
    }
}
