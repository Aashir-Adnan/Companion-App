//! One phone connection: handshake, then route envelopes to modules and module output back.
use crate::{app::Companion, transport::Io};
use protocol::{read_frame, ready_msg, server_auth, unwrap, wrap, write_frame};
use serde_json::{json, Value};
use std::{collections::HashMap, sync::Arc, time::Duration};
use tokio::{io::split, sync::mpsc, task::JoinSet, time::timeout};

pub async fn run(app: Arc<Companion>, io: Io, label: String, transport: &'static str) {
    app.event(transport, &format!("connection from {label}, starting handshake"));
    match session(&app, io, &label, transport).await {
        Ok(()) => app.event(transport, &format!("{label} disconnected")),
        Err(e) => app.event(transport, &format!("{label} ended: {e}")),
    }
}

async fn session(app: &Arc<Companion>, mut io: Io, label: &str, transport: &'static str) -> anyhow::Result<()> {
    let pairs = app.store.secrets();
    let secrets: Vec<Vec<u8>> = pairs.iter().map(|p| p.1.clone()).collect();
    // wrong/missing auth: close without detail
    let (idx, ready_mac) = timeout(Duration::from_secs(10), server_auth(&mut io, &secrets))
        .await
        .map_err(|_| anyhow::anyhow!("auth timeout"))??;
    let mut forgotten = app.forgotten(); // subscribe before auth so a Forget during the handshake is seen
    let (mut rd, mut wr) = split(io);
    let phone_id = pairs[idx].0.clone();
    app.store.mark_authed(&phone_id)?;

    let mods = app.registry.all();
    let names: Vec<&str> = mods.iter().map(|m| m.name()).collect();
    let status: serde_json::Map<String, Value> = mods.iter().map(|m| (m.name().to_string(), json!({"status":m.status()}))).collect();
    write_frame(&mut wr, &ready_msg(&ready_mac, &names, Value::Object(status), &app.version)).await?;
    app.event(transport, &format!("handshake ok with {label}"));
    app.phone_connected(&phone_id, true);

    // Single writer task; every sender goes through `out` so frames never interleave.
    let (out, mut out_rx) = mpsc::channel::<Value>(256);
    let writer = tokio::spawn(async move {
        while let Some(m) = out_rx.recv().await {
            match write_frame(&mut wr, &m).await {
                Ok(()) => {}
                Err(protocol::Error::TooLarge(n)) => {
                    // e.g. a sound.image over 1 MiB: fail that command instead of the connection
                    tracing::warn!("dropping {n}-byte frame");
                    if m["type"] == "result" {
                        let r = wrap(m["module"].as_str().unwrap_or("core"), json!({"type":"result","id":m["id"],"ok":false,"code":"payload-too-large"}));
                        if write_frame(&mut wr, &r).await.is_err() { break }
                    }
                }
                Err(_) => break,
            }
        }
    });

    let mut tasks = JoinSet::new();
    let mut to_mod: HashMap<&'static str, mpsc::Sender<Value>> = HashMap::new();
    for m in mods {
        let name = m.name();
        let (tx, rx) = mpsc::channel(64);
        let (mtx, mut mrx) = mpsc::channel::<Value>(256);
        m.attach(rx, mtx);
        to_mod.insert(name, tx);
        let o = out.clone();
        tasks.spawn(async move {
            while let Some(v) = mrx.recv().await {
                if o.send(wrap(name, v)).await.is_err() { break }
            }
        });
        let (o, mut w) = (out.clone(), m.watch());
        tasks.spawn(async move {
            while w.changed().await.is_ok() {
                let s = *w.borrow_and_update();
                if o.send(wrap("core", json!({"type":"status", name: {"status":s}}))).await.is_err() { break }
            }
        });
    }

    let res = loop {
        // (read_frame is not cancel-safe, but when `forgotten` wins we never read again)
        let msg = tokio::select! {
            m = read_frame(&mut rd) => match m {
                Ok(m) => m,
                Err(e) => break Err(e.into()),
            },
            f = forgotten.recv() => match f {
                Ok(id) if id != phone_id => continue,
                Err(tokio::sync::broadcast::error::RecvError::Lagged(_)) => continue,
                _ => break Err(anyhow::anyhow!("phone was forgotten")),
            },
        };
        let (module, payload) = unwrap(msg);
        match module.as_str() {
            "core" if payload["type"] == "ping" => {
                let _ = out.send(wrap("core", json!({"type":"pong"}))).await;
            }
            "core" => {}
            m => match to_mod.get(m) {
                Some(tx) => {
                    if payload["type"] == "command" && matches!(payload["command"].as_str(), Some("sound.press" | "sound.play")) { app.note_press() }
                    if tx.send(payload).await.is_err() { break Ok(()) } }
                None => tracing::debug!("ignoring unknown module {m:?}"),
            },
        }
    };
    drop(to_mod); // closes module sessions (SoundDeck upstream releases held presses)
    tasks.abort_all();
    drop(out);
    let _ = writer.await;
    app.phone_connected(&phone_id, false);
    res
}
