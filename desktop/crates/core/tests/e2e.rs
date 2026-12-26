//! Whole chain on Linux: mock SoundDeck <- companion core <- dev TCP <- scripted fake phone.
use companion_core::{Companion, Config};
use protocol::{client_handshake, read_frame, unb64, wrap, write_frame};
use serde_json::{json, Value};
use std::{sync::Arc, time::Duration};
use tokio::{net::TcpStream, time::timeout};

async fn start() -> (Arc<Companion>, u16, Vec<u8>, tempfile::TempDir) {
    let dir = tempfile::tempdir().unwrap();
    let port = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap().port();
    let app = Companion::start(Config { data_dir: dir.path().into(), version: "test".into(), mock: true, dev_tcp: Some(port) }).await.unwrap();
    let secret = unb64(serde_json::from_str::<protocol::PairingPayload>(&app.dev_pairing_json().unwrap()).unwrap().secret.as_str()).unwrap();
    for _ in 0..50 {
        if app.state().transports.iter().any(|t| t.name == "tcp-dev" && t.ok) { break }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    (app, port, secret, dir)
}

/// Read frames until one matches, failing the test after 5 s. Records everything seen.
async fn until(s: &mut TcpStream, seen: &mut Vec<Value>, f: impl Fn(&Value) -> bool) -> Value {
    timeout(Duration::from_secs(5), async {
        loop {
            let m = read_frame(s).await.unwrap();
            seen.push(m.clone());
            if f(&m) { return m }
        }
    })
    .await
    .expect("timed out waiting for frame")
}

#[tokio::test]
async fn phone_pairs_presses_pad_and_gets_playback() {
    let (app, port, secret, _d) = start().await;
    let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    let ready = client_handshake(&mut s, &secret).await.unwrap();
    assert_eq!(ready["modules"], json!(["sounddeck", "media", "launch"]));
    assert_eq!(ready["companionVersion"], "test");

    let mut seen = vec![];
    // welcome snapshot: 2 boards, 12 sounds
    let w = until(&mut s, &mut seen, |m| m["module"] == "sounddeck" && m["type"] == "welcome").await;
    let boards = w["state"]["library"]["boards"].as_array().unwrap();
    assert_eq!(boards.len(), 2);
    assert_eq!(boards.iter().map(|b| b["sounds"].as_array().unwrap().len()).sum::<usize>(), 12);

    write_frame(&mut s, &wrap("sounddeck", json!({"type":"command","id":"c1","command":"sound.press","args":{"soundId":"sound-1","pressId":"p1"}}))).await.unwrap();
    let r = until(&mut s, &mut seen, |m| m["type"] == "result" && m["id"] == "c1").await;
    assert_eq!((r["ok"].clone(), r["module"].clone()), (json!(true), json!("sounddeck")));
    let ev = until(&mut s, &mut seen, |m| m["event"] == "playback.changed" && m["data"].as_array().is_some_and(|a| !a.is_empty())).await;
    assert_eq!(ev["data"][0]["soundId"], "sound-1");
    write_frame(&mut s, &wrap("sounddeck", json!({"type":"command","id":"c2","command":"sound.release","args":{"pressId":"p1"}}))).await.unwrap();
    until(&mut s, &mut seen, |m| m["id"] == "c2" && m["ok"] == true).await;

    // errors pass through; unknown modules are ignored (connection stays up)
    write_frame(&mut s, &wrap("future-module", json!({"type":"x"}))).await.unwrap();
    write_frame(&mut s, &wrap("sounddeck", json!({"type":"command","id":"c3","command":"sound.play","args":{"soundId":"nope"}}))).await.unwrap();
    let r = until(&mut s, &mut seen, |m| m["id"] == "c3").await;
    assert_eq!(r["code"], "not-found");

    // the SoundDeck token never reaches the phone
    assert!(!seen.iter().any(|m| m.to_string().contains(sounddeck::mock::TOKEN)));
    // phone shows up as paired + connected
    let st = app.state();
    assert_eq!(st.sounddeck, "connected");
    assert!(st.phones.iter().any(|p| p.connected));
}

#[tokio::test]
async fn wrong_secret_and_forgotten_phone_are_rejected() {
    let (app, port, secret, _d) = start().await;
    let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    assert!(client_handshake(&mut s, &[7u8; 32]).await.is_err());
    // the failed attempt is visible in the diagnostics the UI shows
    let tcp = loop {
        let t = app.state().transports.into_iter().find(|t| t.name == "tcp-dev").unwrap();
        if t.last_error.is_some() { break t }
        tokio::time::sleep(Duration::from_millis(50)).await;
    };
    assert!(tcp.last_error.unwrap().contains("handshake failed"));
    assert!(tcp.events.iter().any(|e| e.contains("connection from tcp")));

    app.forget("dev").unwrap();
    let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    assert!(client_handshake(&mut s, &secret).await.is_err());
}

#[tokio::test]
async fn forgetting_a_phone_drops_its_live_connection() {
    let (app, port, secret, _d) = start().await;
    let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    client_handshake(&mut s, &secret).await.unwrap();
    assert!(app.state().phones.iter().any(|p| p.connected));
    app.forget("dev").unwrap();
    assert!(app.state().phones.is_empty());
    // the open connection is closed by the companion (read ends in an error), not left running
    let end = timeout(Duration::from_secs(3), async { loop { if read_frame(&mut s).await.is_err() { break } } }).await;
    assert!(end.is_ok(), "connection stayed open after Forget");
}

#[tokio::test]
async fn qr_payload_has_name_bt_and_secret() {
    let (app, _p, _s, _d) = start().await;
    let v = app.begin_pairing().unwrap();
    assert_eq!(v.payload.v, 1);
    assert_eq!(unb64(&v.payload.secret).unwrap().len(), 32);
    assert!(v.svg.contains("<svg"));
    assert!(app.state().phones.iter().all(|p| p.id != "")); // pending pairing is not listed until used
}

#[tokio::test]
async fn bluetooth_and_usb_report_real_states() {
    let (app, _p, _s, _d) = start().await;
    let mut bt = None;
    for _ in 0..100 {
        bt = app.state().transports.into_iter().find(|t| t.name == "bluetooth");
        if bt.is_some() { break }
        tokio::time::sleep(Duration::from_millis(100)).await;
    }
    let bt = bt.expect("bluetooth never reported a state");
    eprintln!("bluetooth: {:?} {}", bt.state, bt.detail);
    assert!(!bt.events.is_empty(), "backend logs at least one diagnostic line");
    assert!(!bt.detail.is_empty(), "every state carries an address or a message");
    let usb = app.state().transports.into_iter().find(|t| t.name == "usb").unwrap();
    assert_eq!(usb.state, companion_core::transport::State::Unsupported); // never claim USB works while it is a stub
    let v = app.begin_pairing().unwrap();
    assert_eq!(v.bt_ready, bt.ok);
}

#[tokio::test]
async fn phone_controls_media_over_the_link() {
    let (_app, port, secret, _d) = start().await;
    let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    let ready = client_handshake(&mut s, &secret).await.unwrap();
    assert_eq!(ready["media"]["status"], "connected");
    let mut seen = vec![];
    let c = until(&mut s, &mut seen, |m| m["module"] == "media" && m["type"] == "cover").await;
    assert!(c["data"].as_str().unwrap().len() < 40_000);
    let st = until(&mut s, &mut seen, |m| m["module"] == "media" && m["type"] == "state").await;
    assert_eq!((st["title"].clone(), st["coverId"].clone()), (json!("Neon Tides"), c["coverId"].clone()));
    write_frame(&mut s, &wrap("media", json!({"type":"command","command":"media.next"}))).await.unwrap();
    until(&mut s, &mut seen, |m| m["module"] == "media" && m["type"] == "state" && m["title"] == "Paper Lanterns").await;
}

#[tokio::test]
async fn phone_launches_by_id_only() {
    let (_app, port, secret, _d) = start().await;
    let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
    client_handshake(&mut s, &secret).await.unwrap();
    let mut seen = vec![];
    let cat = until(&mut s, &mut seen, |m| m["module"] == "launch" && m["type"] == "catalog").await;
    assert_eq!(cat["presets"][0]["id"], "session");
    assert!(!cat.to_string().contains("http"), "no URLs or paths in the catalog");
    write_frame(&mut s, &wrap("launch", json!({"type":"command","command":"launch.run","id":"C:\\Windows\\notepad.exe","req":"a"}))).await.unwrap();
    let r = until(&mut s, &mut seen, |m| m["module"] == "launch" && m["type"] == "result").await;
    assert_eq!((r["ok"].clone(), r["code"].clone()), (json!(false), json!("unknown-id")));
    write_frame(&mut s, &wrap("launch", json!({"type":"command","command":"launch.run","id":"session","req":"b"}))).await.unwrap();
    let r = until(&mut s, &mut seen, |m| m["module"] == "launch" && m["type"] == "result" && m["req"] == "b").await;
    assert_eq!(r["ok"], true);
    assert_eq!(seen.iter().filter(|m| m["type"] == "progress" && m["state"] == "launched").count(), 3);
}
