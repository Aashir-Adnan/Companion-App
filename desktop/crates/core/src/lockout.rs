//! Per-source handshake throttle: `MAX_FAILS` failed handshakes within `WINDOW` lock that source
//! (IP for Wi-Fi/TCP, MAC for Bluetooth) out for `LOCK`. Beginning a new pairing clears it, so a
//! phone that failed with a stale pairing can pair again at once.
use std::{collections::HashMap, sync::Mutex, time::{Duration, Instant}};

pub const MAX_FAILS: u32 = 5;
pub const WINDOW: Duration = Duration::from_secs(60);
pub const LOCK: Duration = Duration::from_secs(300);
const MAX_SOURCES: usize = 1024;

#[derive(Default)]
pub struct Lockout(Mutex<HashMap<String, (u32, Instant, Option<Instant>)>>);

impl Lockout {
    /// false = locked out right now: close without a handshake.
    pub fn allowed(&self, src: &str, now: Instant) -> bool {
        self.0.lock().unwrap().get(src).and_then(|e| e.2).is_none_or(|until| now >= until)
    }
    pub fn failed(&self, src: &str, now: Instant) {
        let mut m = self.0.lock().unwrap();
        if m.len() >= MAX_SOURCES {
            m.retain(|_, e| e.2.is_some_and(|u| u > now) || now - e.1 < WINDOW); // forget old, unlocked sources
        }
        let e = m.entry(src.to_string()).or_insert((0, now, None));
        if now - e.1 > WINDOW || e.2.is_some_and(|u| now >= u) {
            *e = (0, now, None);
        }
        e.0 += 1;
        if e.0 >= MAX_FAILS {
            e.2 = Some(now + LOCK);
        }
    }
    pub fn succeeded(&self, src: &str) {
        self.0.lock().unwrap().remove(src);
    }
    pub fn clear(&self) {
        self.0.lock().unwrap().clear();
    }
}

/// Lockout key for a connection label: "wifi 192.168.1.5:50123" -> "wifi 192.168.1.5" (the port changes per connect).
pub fn source_key(label: &str) -> String {
    match label.rsplit_once(' ').and_then(|(t, a)| Some((t, a.parse::<std::net::SocketAddr>().ok()?))) {
        Some((t, a)) => format!("{t} {}", a.ip()),
        None => label.to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn locks_after_max_fails_then_expires_and_success_resets() {
        let (l, t0) = (Lockout::default(), Instant::now());
        for _ in 0..MAX_FAILS - 1 {
            l.failed("a", t0);
        }
        assert!(l.allowed("a", t0));
        l.failed("a", t0);
        assert!(!l.allowed("a", t0));
        assert!(l.allowed("b", t0), "other sources are not affected");
        assert!(!l.allowed("a", t0 + LOCK - Duration::from_secs(1)));
        assert!(l.allowed("a", t0 + LOCK));
        // after expiry one more failure does not re-lock immediately
        l.failed("a", t0 + LOCK);
        assert!(l.allowed("a", t0 + LOCK));
        // fails spread wider than the window never lock
        let l = Lockout::default();
        for i in 0..10 {
            l.failed("c", t0 + (WINDOW + Duration::from_secs(1)) * i);
        }
        assert!(l.allowed("c", t0 + (WINDOW + Duration::from_secs(1)) * 9));
        l.failed("d", t0);
        l.succeeded("d");
        l.clear();
    }

    #[test]
    fn source_key_drops_the_port() {
        assert_eq!(source_key("wifi 192.168.1.5:50123"), "wifi 192.168.1.5");
        assert_eq!(source_key("tcp [fe80::1]:9"), "tcp fe80::1");
        assert_eq!(source_key("bluetooth AA:BB:CC:DD:EE:FF"), "bluetooth AA:BB:CC:DD:EE:FF");
    }
}
