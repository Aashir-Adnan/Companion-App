//! Paired-phone store. shortcut: secrets live in `pairings.json` (0600 on unix, user-profile ACLs on
//! Windows) instead of the OS keychain; upgrade to the `keyring` crate if that is ever required.
use serde::{Deserialize, Serialize};
use std::{path::PathBuf, sync::Mutex, time::{SystemTime, UNIX_EPOCH}};

const PENDING_TTL_MS: u64 = 15 * 60 * 1000;

#[derive(Serialize, Deserialize, Clone, Debug)]
pub struct Pairing {
    pub id: String,
    pub label: String,
    /// base64url, 32 random bytes. Never leaves this process except in the pairing QR.
    pub secret: String,
    pub created_ms: u64,
    pub last_seen_ms: Option<u64>,
    /// false until a phone has authenticated with it once (QR shown but not scanned yet).
    pub confirmed: bool,
}

pub struct Store {
    path: PathBuf,
    items: Mutex<Vec<Pairing>>,
}

fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap().as_millis() as u64
}

impl Store {
    pub fn open(dir: impl Into<PathBuf>) -> anyhow::Result<Self> {
        let dir = dir.into();
        std::fs::create_dir_all(&dir)?;
        let path = dir.join("pairings.json");
        let mut items: Vec<Pairing> = match std::fs::read(&path) {
            Ok(b) => serde_json::from_slice(&b)?,
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => vec![],
            Err(e) => return Err(e.into()),
        };
        items.retain(|p| p.confirmed || now().saturating_sub(p.created_ms) < PENDING_TTL_MS);
        Ok(Self { path, items: Mutex::new(items) })
    }

    fn save(&self, items: &[Pairing]) -> anyhow::Result<()> {
        use std::io::Write;
        let dir = self.path.parent().unwrap();
        let mut f = tempfile::NamedTempFile::new_in(dir)?; // created 0600
        f.write_all(&serde_json::to_vec_pretty(items)?)?;
        f.persist(&self.path)?;
        Ok(())
    }

    /// New pending pairing (shown as a QR). Older unconfirmed ones are dropped.
    pub fn begin(&self) -> anyhow::Result<Pairing> {
        let mut items = self.items.lock().unwrap();
        items.retain(|p| p.confirmed);
        let p = Pairing {
            id: protocol::b64(&rand::random::<[u8; 6]>()),
            label: String::new(),
            secret: protocol::new_secret(),
            created_ms: now(),
            last_seen_ms: None,
            confirmed: false,
        };
        items.push(p.clone());
        self.save(&items)?;
        Ok(p)
    }

    /// Pending pairing with a fixed secret (dev: lets a developer reuse one secret across restarts).
    pub fn ensure_dev(&self) -> anyhow::Result<Pairing> {
        let mut items = self.items.lock().unwrap();
        if let Some(p) = items.iter().find(|p| p.id == "dev") {
            return Ok(p.clone());
        }
        let p = Pairing { id: "dev".into(), label: "Dev phone".into(), secret: protocol::new_secret(), created_ms: now(), last_seen_ms: None, confirmed: true };
        items.push(p.clone());
        self.save(&items)?;
        Ok(p)
    }

    /// (id, secret bytes) for every pairing, for the handshake.
    pub fn secrets(&self) -> Vec<(String, Vec<u8>)> {
        self.items.lock().unwrap().iter().filter_map(|p| Some((p.id.clone(), protocol::unb64(&p.secret)?))).collect()
    }

    /// A phone authenticated with `id`: confirm it and record the time.
    pub fn mark_authed(&self, id: &str) -> anyhow::Result<()> {
        let mut items = self.items.lock().unwrap();
        let n = items.iter().filter(|p| p.confirmed).count();
        if let Some(p) = items.iter_mut().find(|p| p.id == id) {
            if !p.confirmed {
                p.confirmed = true;
                p.label = format!("Phone {}", n + 1);
            }
            p.last_seen_ms = Some(now());
        }
        self.save(&items)
    }

    pub fn forget(&self, id: &str) -> anyhow::Result<()> {
        let mut items = self.items.lock().unwrap();
        items.retain(|p| p.id != id);
        self.save(&items)
    }

    pub fn confirmed(&self) -> Vec<Pairing> {
        self.items.lock().unwrap().iter().filter(|p| p.confirmed).cloned().collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lifecycle_and_persistence() {
        let d = tempfile::tempdir().unwrap();
        let s = Store::open(d.path()).unwrap();
        let p = s.begin().unwrap();
        assert!(s.confirmed().is_empty());
        s.mark_authed(&p.id).unwrap();
        let s2 = Store::open(d.path()).unwrap();
        assert_eq!(s2.confirmed()[0].label, "Phone 1");
        assert_eq!(s2.secrets().len(), 1);
        s2.forget(&p.id).unwrap();
        assert!(s2.secrets().is_empty());
        // gone from disk too, not just from memory
        assert!(Store::open(d.path()).unwrap().secrets().is_empty());
        s2.forget("unknown").unwrap(); // forgetting twice is harmless
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let s3 = Store::open(d.path()).unwrap();
            s3.begin().unwrap();
            let m = std::fs::metadata(d.path().join("pairings.json")).unwrap().permissions().mode();
            assert_eq!(m & 0o077, 0);
        }
    }
}
