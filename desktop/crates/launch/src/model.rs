//! What the desktop may launch. Stored in `launch.json`; the phone can only name an id from here.
use serde::{Deserialize, Serialize};

/// What a launcher does. All fields are chosen on the PC; none ever comes from the phone.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
#[serde(tag = "kind", rename_all = "lowercase")]
pub enum Target {
    /// Start a program. `path` must be absolute; started without a shell.
    Exe { path: String, #[serde(default)] args: Vec<String> },
    /// Open a URI through the OS handler (`discord:`, `spotify:`, https).
    Uri { uri: String },
    /// An installed app from the desktop's own enumeration: a Start Menu shortcut path (Windows) or desktop-file id (Linux).
    App { app: String },
    /// Open `url` in a browser: the launcher's own `browser`, else the config-wide choice, else the system default.
    Browser { #[serde(default)] browser: Option<String>, #[serde(default)] url: Option<String> },
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Launcher {
    pub id: String,
    pub name: String,
    /// Icon key the phone knows how to draw (discord, spotify, browser, jam, app, link). Unknown keys fall back to "app".
    #[serde(default = "app_icon")]
    pub icon: String,
    pub target: Target,
    /// Process name; when it is running an Exe launcher is skipped ("already running").
    #[serde(default)]
    pub process: Option<String>,
}
fn app_icon() -> String { "app".into() }

/// An ordered list of launcher ids, run with one tap.
#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Preset {
    pub id: String,
    pub name: String,
    #[serde(default = "app_icon")]
    pub icon: String,
    pub launchers: Vec<String>,
}

#[derive(Serialize, Deserialize, Clone, Debug, PartialEq)]
pub struct Config {
    pub launchers: Vec<Launcher>,
    pub presets: Vec<Preset>,
    /// Chosen browser id (from the enumerated list); None = system default.
    #[serde(default)]
    pub browser: Option<String>,
    /// Spotify Jam invite link pasted on the PC; opened by the launcher id `jam`.
    #[serde(default)]
    pub jam_url: Option<String>,
}

/// Most entries the carousel may hold.
pub const MAX_ENTRIES: usize = 24;
pub const JAM_ID: &str = "jam";

impl Default for Config {
    fn default() -> Self {
        let l = |id: &str, name: &str, icon: &str, target, process: Option<&str>| Launcher { id: id.into(), name: name.into(), icon: icon.into(), target, process: process.map(Into::into) };
        Config {
            launchers: vec![
                l("discord", "Discord", "discord", Target::Uri { uri: "discord://".into() }, Some("Discord")),
                l("browser", "Browser", "browser", Target::Browser { browser: None, url: Some("https://www.google.com".into()) }, None),
                l("spotify", "Spotify", "spotify", Target::Uri { uri: "spotify:".into() }, Some("Spotify")),
            ],
            presets: vec![Preset { id: "session".into(), name: "Start session".into(), icon: "rocket".into(), launchers: vec!["discord".into(), "browser".into(), "spotify".into()] }],
            browser: None,
            jam_url: None,
        }
    }
}

pub fn valid_id(s: &str) -> bool {
    !s.is_empty() && s.len() <= 32 && s.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-')
}
