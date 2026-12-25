use serde::Deserialize;
use std::path::PathBuf;

#[derive(Deserialize, Clone, Debug)]
pub struct Discovery {
    pub enabled: bool,
    #[serde(default = "default_host")]
    pub host: String,
    pub port: u16,
    pub token: String,
}
fn default_host() -> String {
    "127.0.0.1".into()
}

impl Discovery {
    /// Address to dial locally (a 0.0.0.0 bind is reached via loopback).
    pub fn url(&self) -> String {
        format!("ws://127.0.0.1:{}/", self.port)
    }
}

#[derive(Clone, Debug)]
pub enum Source {
    /// Read `<userData>/external-control.json` on every attempt (the user may toggle/regenerate).
    File,
    /// Fixed value (mock mode, tests).
    Fixed(Discovery),
}

/// Candidate userData dirs: `SOUNDDECK_USER_DATA`, else `<appData>/{sounddeck-studio,SoundDeck Studio}`.
/// `dirs::config_dir()` is exactly Electron's appData on all three OSes
/// (macOS ~/Library/Application Support, Windows %APPDATA%, Linux $XDG_CONFIG_HOME or ~/.config).
pub fn candidate_paths() -> Vec<PathBuf> {
    const F: &str = "external-control.json";
    if let Some(d) = std::env::var_os("SOUNDDECK_USER_DATA").filter(|d| !d.is_empty()) {
        return vec![PathBuf::from(d).join(F)];
    }
    let Some(base) = dirs::config_dir() else { return vec![] };
    ["sounddeck-studio", "SoundDeck Studio"].iter().map(|n| base.join(n).join(F)).collect()
}

impl Source {
    /// None = no discovery file (SoundDeck not installed/never started).
    pub fn read(&self) -> Option<Discovery> {
        match self {
            Source::Fixed(d) => Some(d.clone()),
            Source::File => candidate_paths().iter().find_map(|p| serde_json::from_slice(&std::fs::read(p).ok()?).ok()),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn env_override_and_parse() {
        let d = std::env::temp_dir().join(format!("sd-disc-{}", std::process::id()));
        std::fs::create_dir_all(&d).unwrap();
        std::fs::write(d.join("external-control.json"), r#"{"enabled":true,"protocol":1,"host":"0.0.0.0","port":4242,"token":"t","allowLan":true,"appVersion":"1","appPath":"/x"}"#).unwrap();
        std::env::set_var("SOUNDDECK_USER_DATA", &d);
        let got = Source::File.read().unwrap();
        assert_eq!((got.port, got.token.as_str(), got.enabled), (4242, "t", true));
        assert_eq!(got.url(), "ws://127.0.0.1:4242/");
        std::fs::remove_dir_all(&d).ok();
    }
}
