//! In-memory player for tests and `--mock`: three fictional tracks with generated covers.
use crate::{downscale_jpeg, Backend, Cmd, Snapshot, COVER_PX};
use async_trait::async_trait;
use std::sync::{Arc, Mutex};

pub struct State {
    pub idx: usize,
    pub playing: bool,
    pub volume: f32,
}
pub struct Mock {
    state: Arc<Mutex<State>>,
    covers: Vec<Arc<Vec<u8>>>,
}
const TRACKS: [(&str, &str, [u8; 3]); 3] = [("Neon Tides", "Aria Vale", [232, 106, 168]), ("Paper Lanterns", "The Low Hours", [240, 178, 62]), ("Static Bloom", "Mono Fern", [63, 224, 205])];

impl Mock {
    pub fn new() -> (Arc<Self>, Arc<Mutex<State>>) {
        let covers = TRACKS
            .iter()
            .map(|(_, _, c)| {
                let img = image::RgbImage::from_fn(240, 240, |x, y| image::Rgb([c[0].saturating_sub((y / 3) as u8), c[1], c[2].saturating_add((x / 4) as u8)]));
                let mut png = Vec::new();
                image::DynamicImage::ImageRgb8(img).write_to(&mut std::io::Cursor::new(&mut png), image::ImageFormat::Png).unwrap();
                Arc::new(downscale_jpeg(&png, COVER_PX).unwrap())
            })
            .collect();
        let state = Arc::new(Mutex::new(State { idx: 0, playing: true, volume: 0.6 }));
        (Arc::new(Self { state: state.clone(), covers }), state)
    }
}

#[async_trait]
impl Backend for Mock {
    fn supported(&self) -> bool {
        true
    }
    async fn snapshot(&self) -> Snapshot {
        let s = self.state.lock().unwrap();
        let (title, artist, _) = TRACKS[s.idx];
        Snapshot { available: true, playing: s.playing, title: title.into(), artist: artist.into(), volume: s.volume, cover: Some(self.covers[s.idx].clone()) }
    }
    async fn command(&self, c: Cmd) {
        let mut s = self.state.lock().unwrap();
        match c {
            Cmd::Toggle => s.playing = !s.playing,
            Cmd::Play => s.playing = true,
            Cmd::Pause => s.playing = false,
            Cmd::Next => s.idx = (s.idx + 1) % TRACKS.len(),
            Cmd::Prev => s.idx = (s.idx + TRACKS.len() - 1) % TRACKS.len(),
        }
    }
    async fn set_volume(&self, v: f32) {
        self.state.lock().unwrap().volume = v;
    }
}
