use sounddeck::{Discovery, SoundDeck, Source, Status};
use std::time::Duration;

async fn settle(sd: &SoundDeck, want: Status) {
    for _ in 0..50 {
        if sd.status() == want { return }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    panic!("status stuck at {:?}, wanted {want:?}", sd.status());
}
fn disc(enabled: bool, port: u16) -> Source {
    Source::Fixed(Discovery { enabled, host: "127.0.0.1".into(), port, token: "t".into() })
}

#[tokio::test]
async fn disabled_not_running_and_connected() {
    settle(&SoundDeck::new(disc(false, 1), "t"), Status::Disabled).await;
    settle(&SoundDeck::new(disc(true, 1), "t"), Status::NotRunning).await; // port 1: nothing listens
    let m = sounddeck::mock::start().await.unwrap();
    settle(&SoundDeck::new(Source::Fixed(m.discovery), "t"), Status::Connected).await;
}
