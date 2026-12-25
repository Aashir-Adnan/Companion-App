//! Fake Sound Deck Studio External control API v1 server (WS only), so the whole chain runs on
//! Linux where the real app does not exist. Mirrors docs/control-api.md closely enough for a
//! client: hello/welcome, commands/results, events. Not a faithful audio engine.
use crate::Discovery;
use futures_util::{SinkExt, StreamExt};
use serde_json::{json, Map, Value};
use std::{
    collections::HashMap,
    sync::{Arc, Mutex},
    time::{Duration, SystemTime, UNIX_EPOCH},
};
use tokio::{net::TcpListener, sync::broadcast, time::timeout};
use tokio_tungstenite::tungstenite::Message;

pub const TOKEN: &str = "mock-token-not-a-secret";
const BUSES: [&str; 4] = ["micVirtual", "micMonitor", "soundboardVirtual", "soundboardMonitor"];
const TOGGLES: [&str; 6] = ["micPassthrough", "soundboardToVirtualMic", "noiseSuppressionEnabled", "echoCancellationEnabled", "monitorToHeadphones", "hotkeysEnabled"];

struct State {
    active: String,
    voices: Vec<(u64, Value)>,
    next_voice: u64,
    settings: Map<String, Value>,
    volumes: Map<String, Value>,
}
struct Shared {
    st: Mutex<State>,
    ev: broadcast::Sender<Value>,
}

pub struct Mock {
    pub discovery: Discovery,
}

fn library(active: &str) -> Value {
    let names = ["Airhorn", "Applause", "Bruh", "Crickets", "Drumroll", "Error", "Fanfare", "Gong", "Hey", "Ding", "Sad trombone", "Wow"];
    let sound = |i: usize, c: &str| json!({"id":format!("sound-{}", i + 1),"title":names[i],"color":c,"hasImage":false});
    json!({"activeBoardId":active,"boards":[
        {"id":"board-main","name":"Main","color":"#1db7a6","sounds":(0..7).map(|i| sound(i,"#1db7a6")).collect::<Vec<_>>()},
        {"id":"board-memes","name":"Memes","color":"#e0568a","sounds":(7..12).map(|i| sound(i,"#e0568a")).collect::<Vec<_>>()},
    ]})
}
fn now_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as u64
}
fn voices_json(s: &State) -> Value {
    Value::Array(s.voices.iter().map(|v| v.1.clone()).collect())
}
fn valid_id(s: &str) -> bool {
    (1..=128).contains(&s.len()) && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
}

impl Shared {
    fn snapshot(&self) -> Value {
        let s = self.st.lock().unwrap();
        json!({"type":"welcome","protocol":1,"app":{"version":"0.0.0-mock"},"state":{
            "activeBoardId":s.active,"playback":voices_json(&s),"library":library(&s.active),
            "settings":s.settings,"volumes":s.volumes}})
    }
    fn event(&self, name: &str, data: Value) {
        let _ = self.ev.send(json!({"type":"event","event":name,"data":data}));
    }
    fn start_voice(self: &Arc<Self>, sound: &str) {
        let (id, dur) = {
            let mut s = self.st.lock().unwrap();
            s.next_voice += 1;
            let dur = 2.0;
            let id = s.next_voice;
            s.voices.push((id, json!({"soundId":sound,"startedAt":now_ms(),"duration":dur,"loop":false})));
            (id, dur)
        };
        self.playback_changed();
        let me = self.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_secs_f64(dur)).await;
            me.st.lock().unwrap().voices.retain(|v| v.0 != id);
            me.playback_changed();
        });
    }
    fn playback_changed(&self) {
        let v = voices_json(&self.st.lock().unwrap());
        self.event("playback.changed", v);
    }

    /// Returns the `data` of a successful result, or an error code.
    fn command(self: &Arc<Self>, presses: &mut HashMap<String, String>, cmd: &str, a: &Value) -> Result<Option<Value>, &'static str> {
        let s = |k: &str| a.get(k).and_then(Value::as_str).filter(|x| valid_id(x));
        let known = |id: &str| library("").pointer("/boards").unwrap().as_array().unwrap().iter().any(|b| b["sounds"].as_array().unwrap().iter().any(|x| x["id"] == id));
        match cmd {
            "sound.play" | "sound.press" => {
                let id = s("soundId").ok_or("invalid-args")?;
                if cmd == "sound.press" {
                    let p = s("pressId").ok_or("invalid-args")?;
                    if presses.contains_key(p) {
                        return Err("invalid-args");
                    }
                    presses.insert(p.into(), id.into());
                }
                if !known(id) {
                    presses.retain(|_, v| v != id);
                    return Err("not-found");
                }
                self.start_voice(id);
                Ok(None)
            }
            "sound.release" => {
                presses.remove(s("pressId").ok_or("invalid-args")?);
                Ok(None)
            }
            "sound.stop" | "playback.stopAll" => {
                let id = if cmd == "sound.stop" { Some(s("soundId").ok_or("invalid-args")?) } else { None };
                self.st.lock().unwrap().voices.retain(|v| id.is_some_and(|i| v.1["soundId"] != i));
                self.playback_changed();
                Ok(None)
            }
            "board.activate" | "board.cycle" => {
                let ids = ["board-main", "board-memes"];
                let new = if cmd == "board.activate" {
                    ids.iter().find(|i| Some(**i) == s("boardId")).ok_or("not-found")?.to_string()
                } else {
                    let cur = ids.iter().position(|i| *i == self.st.lock().unwrap().active).unwrap();
                    let d = a.get("direction").and_then(Value::as_i64).unwrap_or(1);
                    ids[(cur as i64 + d).rem_euclid(2) as usize].to_string()
                };
                self.st.lock().unwrap().active = new.clone();
                self.event("board.changed", json!({"activeBoardId":new}));
                Ok(None)
            }
            "library.get" => Ok(Some(library(&self.st.lock().unwrap().active))),
            "sound.image" => {
                s("soundId").ok_or("invalid-args")?;
                Ok(Some(json!({"image":null})))
            }
            "setting.set" | "setting.toggle" => {
                let key = a.get("key").and_then(Value::as_str).ok_or("invalid-args")?;
                let mut st = self.st.lock().unwrap();
                let cur = st.settings.get(key).cloned().ok_or("invalid-args")?;
                let val = if cmd == "setting.toggle" {
                    json!(!cur.as_bool().ok_or("invalid-args")?)
                } else {
                    let v = a.get("value").cloned().ok_or("invalid-args")?;
                    if v.is_boolean() != cur.is_boolean() {
                        return Err("invalid-args");
                    }
                    v
                };
                st.settings.insert(key.into(), val.clone());
                let all = Value::Object(st.settings.clone());
                drop(st);
                self.event("settings.changed", all);
                Ok(Some(json!({"key":key,"value":val})))
            }
            "volume.set" | "volume.adjust" | "volume.mute" => {
                let bus = a.get("bus").and_then(Value::as_str).filter(|b| BUSES.contains(b)).ok_or("invalid-args")?;
                let mut st = self.st.lock().unwrap();
                let cur = st.volumes[bus].clone();
                let (mut value, mut muted) = (cur["value"].as_f64().unwrap(), cur["muted"].as_bool().unwrap());
                match cmd {
                    "volume.set" => {
                        value = a.get("value").and_then(Value::as_f64).filter(|v| (0.0..=1.0).contains(v)).ok_or("invalid-args")?;
                        muted = false;
                    }
                    "volume.adjust" => {
                        value = (value + a.get("delta").and_then(Value::as_f64).ok_or("invalid-args")?).clamp(0.0, 1.0);
                        muted = false;
                    }
                    _ => muted = a.get("muted").and_then(Value::as_bool).unwrap_or(!muted),
                }
                let r = json!({"value":value,"muted":muted});
                st.volumes.insert(bus.into(), r.clone());
                let all = Value::Object(st.volumes.clone());
                drop(st);
                self.event("volumes.changed", all);
                Ok(Some(json!({"bus":bus,"value":value,"muted":muted})))
            }
            _ => Err("unknown-command"),
        }
    }
}

async fn serve_conn(sh: Arc<Shared>, tcp: tokio::net::TcpStream) {
    let Ok(mut ws) = tokio_tungstenite::accept_async(tcp).await else { return };
    let hello = match timeout(Duration::from_secs(5), ws.next()).await {
        Ok(Some(Ok(Message::Text(t)))) => serde_json::from_str::<Value>(&t).ok(),
        _ => None,
    };
    let ok = hello.as_ref().is_some_and(|h| h["type"] == "hello" && h["protocol"] == 1 && h["token"] == TOKEN && h["client"]["name"].is_string());
    if !ok {
        let _ = ws.send(Message::text(json!({"type":"error","code":"unauthorized","message":"bad hello","protocol":1}).to_string())).await;
        return;
    }
    let mut ev = sh.ev.subscribe();
    if ws.send(Message::text(sh.snapshot().to_string())).await.is_err() {
        return;
    }
    let mut presses = HashMap::new();
    loop {
        tokio::select! {
            e = ev.recv() => match e {
                Ok(e) => if ws.send(Message::text(e.to_string())).await.is_err() { return },
                Err(broadcast::error::RecvError::Lagged(_)) => {}
                Err(_) => return,
            },
            m = ws.next() => {
                let Some(Ok(Message::Text(t))) = m else { return };
                let Ok(v) = serde_json::from_str::<Value>(&t) else { return };
                if v["type"] != "command" { return }
                let id = v["id"].clone();
                let reply = match (id.as_str().filter(|i| valid_id(i)), v["command"].as_str()) {
                    (Some(_), Some(c)) => match sh.command(&mut presses, c, v.get("args").unwrap_or(&json!({}))) {
                        Ok(None) => json!({"type":"result","id":id,"ok":true}),
                        Ok(Some(d)) => json!({"type":"result","id":id,"ok":true,"data":d}),
                        Err(code) => json!({"type":"result","id":id,"ok":false,"code":code}),
                    },
                    _ => json!({"type":"error","code":"invalid-message","message":"bad command","protocol":1}),
                };
                if ws.send(Message::text(reply.to_string())).await.is_err() { return }
            }
        }
    }
}

/// Start on an ephemeral loopback port. Runs until the process/runtime ends.
pub async fn start() -> std::io::Result<Mock> {
    let l = TcpListener::bind("127.0.0.1:0").await?;
    let port = l.local_addr()?.port();
    let obj = |keys: &[&str], f: &dyn Fn(&str) -> Value| keys.iter().map(|k| (k.to_string(), f(k))).collect::<Map<_, _>>();
    let mut settings = obj(&TOGGLES, &|k| json!(k == "monitorToHeadphones" || k == "hotkeysEnabled"));
    settings.insert("noiseSuppressionModel".into(), json!("dfn3"));
    settings.insert("noiseSuppressionAttenuationDb".into(), json!(100));
    let sh = Arc::new(Shared {
        st: Mutex::new(State { active: "board-main".into(), voices: vec![], next_voice: 0, settings, volumes: obj(&BUSES, &|_| json!({"value":1.0,"muted":false})) }),
        ev: broadcast::channel(64).0,
    });
    tokio::spawn(async move {
        while let Ok((tcp, _)) = l.accept().await {
            tokio::spawn(serve_conn(sh.clone(), tcp));
        }
    });
    Ok(Mock { discovery: Discovery { enabled: true, host: "127.0.0.1".into(), port, token: TOKEN.into() } })
}
