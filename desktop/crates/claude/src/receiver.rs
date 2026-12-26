//! Loopback HTTP receiver for Claude Code's `http` hooks. Hand-rolled (one route, one method) to avoid a server dependency.
//! Guards: bound to 127.0.0.1; browsers are refused (any `Origin` header); `Host` must be loopback (DNS rebinding);
//! bearer token compared in constant time; body capped; short timeouts.
use crate::{hooks::PATH, tracker::Tracker};
use serde_json::Value;
use std::{net::SocketAddr, sync::Arc, time::Duration};
use tokio::{io::{AsyncReadExt, AsyncWriteExt}, net::{TcpListener, TcpStream}, time::timeout};

const MAX_BODY: usize = 8 << 20; // PostToolUse bodies carry tool output; we parse and drop them
const MAX_HEAD: usize = 16 << 10;

pub struct Receiver { pub port: u16, pub tracker: Arc<Tracker> }

/// Binds `127.0.0.1:port` (0 = any free port) and serves until the runtime ends.
pub async fn start(port: u16, token: String, tracker: Arc<Tracker>) -> anyhow::Result<Receiver> {
    let l = TcpListener::bind(SocketAddr::from(([127, 0, 0, 1], port))).await?;
    let port = l.local_addr()?.port();
    let (t, tok) = (tracker.clone(), Arc::new(token));
    tokio::spawn(async move {
        loop {
            let Ok((s, _)) = l.accept().await else { continue };
            let (t, tok) = (t.clone(), tok.clone());
            tokio::spawn(async move {
                let code = timeout(Duration::from_secs(5), handle(s, port, &tok, &t)).await.unwrap_or(408);
                tracing::debug!("claude hook -> {code}");
            });
        }
    });
    Ok(Receiver { port, tracker })
}

pub fn ct_eq(a: &[u8], b: &[u8]) -> bool {
    a.len() == b.len() && a.iter().zip(b).fold(0u8, |d, (x, y)| d | (x ^ y)) == 0
}

async fn reply(s: &mut TcpStream, code: u16) -> u16 {
    let text = match code { 200 => "OK", 400 => "Bad Request", 401 => "Unauthorized", 403 => "Forbidden", 404 => "Not Found", 405 => "Method Not Allowed", 413 => "Payload Too Large", _ => "Error" };
    let body = if code == 200 { "{}" } else { "" };
    let _ = s.write_all(format!("HTTP/1.1 {code} {text}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}", body.len()).as_bytes()).await;
    let _ = s.shutdown().await;
    code
}

async fn handle(mut s: TcpStream, port: u16, token: &str, tracker: &Tracker) -> u16 {
    let mut buf = Vec::new();
    let head_end = loop {
        if let Some(i) = buf.windows(4).position(|w| w == b"\r\n\r\n") { break i }
        if buf.len() > MAX_HEAD { return reply(&mut s, 413).await }
        let mut chunk = [0u8; 2048];
        match s.read(&mut chunk).await { Ok(0) | Err(_) => return 400, Ok(n) => buf.extend_from_slice(&chunk[..n]) }
    };
    let head = String::from_utf8_lossy(&buf[..head_end]).into_owned();
    let mut lines = head.split("\r\n");
    let mut req = lines.next().unwrap_or("").split(' ');
    let (method, path) = (req.next().unwrap_or(""), req.next().unwrap_or(""));
    let hdr = |name: &str| lines.clone().find_map(|l| l.split_once(':').filter(|(k, _)| k.eq_ignore_ascii_case(name)).map(|(_, v)| v.trim().to_string()));

    if hdr("origin").is_some() { return reply(&mut s, 403).await } // a browser; hooks never send Origin
    let host_ok = hdr("host").is_some_and(|h| h == format!("127.0.0.1:{port}") || h == format!("localhost:{port}"));
    if !host_ok { return reply(&mut s, 403).await }
    if path != PATH { return reply(&mut s, 404).await }
    if method != "POST" { return reply(&mut s, 405).await }
    let given = hdr("authorization").and_then(|a| a.strip_prefix("Bearer ").map(str::to_string)).unwrap_or_default();
    if !ct_eq(given.as_bytes(), token.as_bytes()) { return reply(&mut s, 401).await }
    let Some(len) = hdr("content-length").and_then(|v| v.parse::<usize>().ok()) else { return reply(&mut s, 400).await };
    if len > MAX_BODY { return reply(&mut s, 413).await }

    let mut body = buf[head_end + 4..].to_vec();
    while body.len() < len {
        let mut chunk = vec![0u8; (len - body.len()).min(64 << 10)];
        match s.read(&mut chunk).await { Ok(0) | Err(_) => return 400, Ok(n) => body.extend_from_slice(&chunk[..n]) }
    }
    body.truncate(len);
    let Ok(v) = serde_json::from_slice::<Value>(&body) else { return reply(&mut s, 400).await };
    tracker.apply(&v);
    reply(&mut s, 200).await
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    async fn raw(port: u16, req: String) -> String {
        let mut s = TcpStream::connect(("127.0.0.1", port)).await.unwrap();
        s.write_all(req.as_bytes()).await.unwrap();
        let mut out = String::new();
        s.read_to_string(&mut out).await.unwrap();
        out.lines().next().unwrap_or("").to_string()
    }
    fn post(port: u16, extra: &str, body: &str) -> String {
        format!("POST {PATH} HTTP/1.1\r\nHost: 127.0.0.1:{port}\r\n{extra}Content-Length: {}\r\n\r\n{body}", body.len())
    }

    #[test]
    fn constant_time_compare() {
        assert!(ct_eq(b"abc", b"abc") && !ct_eq(b"abc", b"abd") && !ct_eq(b"abc", b"ab"));
    }

    #[tokio::test]
    async fn accepts_only_authorized_loopback_posts() {
        let t = Arc::new(Tracker::default());
        let r = start(0, "tok".into(), t.clone()).await.unwrap();
        let p = r.port;
        let body = json!({"hook_event_name":"UserPromptSubmit","session_id":"a","cwd":"/x/proj","prompt":"hi"}).to_string();
        let auth = "Authorization: Bearer tok\r\n";

        assert!(raw(p, post(p, "", &body)).await.contains("401"), "no token");
        assert!(raw(p, post(p, "Authorization: Bearer nope\r\n", &body)).await.contains("401"), "wrong token");
        assert!(raw(p, post(p, &format!("{auth}Origin: https://evil.example\r\n"), &body)).await.contains("403"), "browser origin");
        assert!(raw(p, format!("POST {PATH} HTTP/1.1\r\nHost: evil.example\r\n{auth}Content-Length: 2\r\n\r\n{{}}")).await.contains("403"), "rebinding host");
        assert!(raw(p, post(p, auth, "not json")).await.contains("400"));
        assert!(raw(p, format!("GET {PATH} HTTP/1.1\r\nHost: 127.0.0.1:{p}\r\n{auth}\r\n")).await.contains("405"));
        assert!(raw(p, format!("POST /other HTTP/1.1\r\nHost: 127.0.0.1:{p}\r\n{auth}Content-Length: 0\r\n\r\n")).await.contains("404"));
        assert!(raw(p, format!("POST {PATH} HTTP/1.1\r\nHost: 127.0.0.1:{p}\r\n{auth}Content-Length: 99999999\r\n\r\n")).await.contains("413"));
        assert!(t.is_empty(), "nothing rejected may reach the tracker");

        assert!(raw(p, post(p, auth, &body)).await.contains("200"));
        assert_eq!(t.snapshot()["sessions"][0]["name"], "proj");
        // lowercase header names are fine too
        assert!(raw(p, format!("POST {PATH} HTTP/1.1\r\nhost: localhost:{p}\r\nauthorization: Bearer tok\r\ncontent-length: {}\r\n\r\n{body}", body.len())).await.contains("200"));
    }
}
