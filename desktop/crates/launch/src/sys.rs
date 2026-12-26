//! Real backends. Windows is the target; Linux (xdg-open / gtk-launch / .desktop files) exists for testing.
//! Nothing here uses a shell: programs get an argv, URIs go to the OS handler.
use crate::{App, Backend, Browser, Open};
use async_trait::async_trait;
use std::process::Command;

pub struct Sys;

/// Lowercase, `.exe` dropped, so `Discord.exe` matches `discord`.
pub fn norm(p: &str) -> String {
    let l = p.to_ascii_lowercase();
    l.strip_suffix(".exe").unwrap_or(&l).to_string()
}

fn spawn(c: &mut Command) -> Result<(), String> {
    c.spawn().map(|_| ()).map_err(|e| e.to_string())
}

#[async_trait]
impl Backend for Sys {
    fn browsers(&self) -> Vec<Browser> {
        #[cfg(windows)]
        { windows_browsers() }
        #[cfg(target_os = "linux")]
        { linux_browsers() }
        #[cfg(not(any(windows, target_os = "linux")))]
        { vec![] }
    }
    fn apps(&self) -> Vec<App> {
        #[cfg(windows)]
        { windows_apps() }
        #[cfg(target_os = "linux")]
        { linux_apps() }
        #[cfg(not(any(windows, target_os = "linux")))]
        { vec![] }
    }
    async fn running(&self, p: &str) -> bool {
        let p = p.to_string();
        tokio::task::spawn_blocking(move || is_running(&p)).await.unwrap_or(false)
    }
    async fn open(&self, w: &Open) -> Result<(), String> {
        let w = w.clone();
        tokio::task::spawn_blocking(move || open_blocking(&w)).await.map_err(|e| e.to_string())?
    }
}

#[cfg(windows)]
fn is_running(p: &str) -> bool {
    let image = if p.to_ascii_lowercase().ends_with(".exe") { p.to_string() } else { format!("{p}.exe") };
    Command::new("tasklist").args(["/FI", &format!("IMAGENAME eq {image}"), "/NH", "/FO", "CSV"]).output().map(|o| String::from_utf8_lossy(&o.stdout).to_ascii_lowercase().contains(&image.to_ascii_lowercase())).unwrap_or(false)
}
#[cfg(target_os = "linux")]
fn is_running(p: &str) -> bool {
    let want = norm(p);
    std::fs::read_dir("/proc").map(|d| d.flatten().any(|e| std::fs::read_to_string(e.path().join("comm")).is_ok_and(|c| norm(c.trim()) == want))).unwrap_or(false)
}
#[cfg(not(any(windows, target_os = "linux")))]
fn is_running(_: &str) -> bool { false }

#[cfg(windows)]
fn open_uri(u: &str) -> Result<(), String> {
    // FileProtocolHandler takes one argv entry and hands it to the registered handler: no shell parsing.
    spawn(Command::new("rundll32.exe").args(["url.dll,FileProtocolHandler", u]))
}
#[cfg(not(windows))]
fn open_uri(u: &str) -> Result<(), String> {
    spawn(Command::new("xdg-open").arg(u))
}

#[cfg(windows)]
fn open_app(a: &str) -> Result<(), String> { open_uri(a) } // the shell opens a .lnk like a double-click
#[cfg(not(windows))]
fn open_app(a: &str) -> Result<(), String> { spawn(Command::new("gtk-launch").arg(a)) }

fn open_blocking(w: &Open) -> Result<(), String> {
    match w {
        Open::Exe { path, args } => spawn(Command::new(path).args(args)),
        Open::Uri(u) => open_uri(u),
        Open::App(a) => open_app(a),
        Open::Browser { browser, url } => {
            #[cfg(windows)]
            { let mut c = Command::new(&browser.exec); if let Some(u) = url { c.arg(u); } spawn(&mut c) }
            #[cfg(not(windows))]
            { let mut c = Command::new("gtk-launch"); c.arg(&browser.exec); if let Some(u) = url { c.arg(u); } spawn(&mut c) }
        }
    }
}

/// Parse `reg query HKLM\SOFTWARE\Clients\StartMenuInternet /s` output into browsers.
/// Keys: `...\StartMenuInternet\<Id>` (default value = display name) and `...\<Id>\shell\open\command` (default = command line).
#[cfg_attr(not(windows), allow(dead_code))]
pub fn parse_reg_browsers(out: &str) -> Vec<Browser> {
    let (mut names, mut cmds): (Vec<(String, String)>, Vec<(String, String)>) = (vec![], vec![]);
    let mut key: Option<(String, bool)> = None; // (browser id, is the command key)
    for line in out.lines() {
        let t = line.trim();
        if let Some(rest) = t.strip_prefix("HKEY_") {
            let after = rest.split("StartMenuInternet\\").nth(1).unwrap_or("");
            let mut parts = after.split('\\');
            let id = parts.next().unwrap_or("").to_string();
            let tail: Vec<&str> = parts.collect();
            key = match (id.is_empty(), tail.as_slice()) {
                (true, _) => None,
                (false, []) => Some((id, false)),
                (false, [a, b, c]) if a.eq_ignore_ascii_case("shell") && b.eq_ignore_ascii_case("open") && c.eq_ignore_ascii_case("command") => Some((id, true)),
                _ => None,
            };
        } else if let (Some((id, is_cmd)), Some(v)) = (&key, t.strip_prefix("(Default)")) {
            let val = v.trim().strip_prefix("REG_SZ").map(|s| s.trim().to_string()).unwrap_or_default();
            if val.is_empty() { continue }
            if *is_cmd { cmds.push((id.clone(), val)) } else { names.push((id.clone(), val)) }
        }
    }
    let mut res: Vec<Browser> = vec![];
    for (id, cmd) in cmds {
        let exe = if let Some(r) = cmd.strip_prefix('"') { r.split('"').next().unwrap_or("").to_string() } else { cmd.split(".exe").next().map(|s| format!("{s}.exe")).unwrap_or_default() };
        if !crate::valid_exe_path(&exe) || res.iter().any(|b| b.id == slug(&id)) { continue }
        let name = names.iter().find(|n| n.0 == id).map(|n| n.1.clone()).unwrap_or_else(|| id.clone());
        res.push(Browser { id: slug(&id), name, exec: exe });
    }
    res
}
fn slug(s: &str) -> String {
    let v: String = s.to_ascii_lowercase().chars().map(|c| if c.is_ascii_alphanumeric() { c } else { '-' }).collect();
    v.trim_matches('-').chars().take(32).collect()
}

#[cfg(windows)]
fn windows_browsers() -> Vec<Browser> {
    let mut all: Vec<Browser> = vec![];
    for hive in ["HKLM", "HKCU"] {
        if let Ok(o) = Command::new("reg").args(["query", &format!("{hive}\\SOFTWARE\\Clients\\StartMenuInternet"), "/s"]).output() {
            for b in parse_reg_browsers(&String::from_utf8_lossy(&o.stdout)) { if !all.iter().any(|x| x.id == b.id) { all.push(b) } }
        }
    }
    all
}

/// Start Menu shortcuts (all users + current user), two folders deep, skipping uninstallers.
#[cfg(windows)]
fn windows_apps() -> Vec<App> {
    let mut roots = vec![];
    for v in ["ProgramData", "APPDATA"] { if let Some(p) = std::env::var_os(v) { roots.push(std::path::Path::new(&p).join("Microsoft/Windows/Start Menu/Programs")) } }
    let mut out: Vec<App> = vec![];
    fn walk(d: &std::path::Path, depth: u8, out: &mut Vec<App>) {
        for e in std::fs::read_dir(d).into_iter().flatten().flatten() {
            let p = e.path();
            if p.is_dir() { if depth < 2 { walk(&p, depth + 1, out) } continue }
            let (Some(name), Some("lnk")) = (p.file_stem().and_then(|s| s.to_str()), p.extension().and_then(|x| x.to_str())) else { continue };
            let path = p.to_string_lossy().into_owned();
            if name.to_lowercase().contains("uninstall") || !crate::valid_exe_path(&path) { continue }
            let id = slug(name);
            if !id.is_empty() && !out.iter().any(|a| a.id == id) { out.push(App { id, name: name.chars().take(40).collect(), app: path }) }
        }
    }
    for r in roots { walk(&r, 0, &mut out) }
    out.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    out
}

/// Visible `.desktop` applications.
#[cfg(target_os = "linux")]
fn linux_apps() -> Vec<App> {
    let mut res: Vec<App> = vec![];
    for e in std::fs::read_dir("/usr/share/applications").into_iter().flatten().flatten() {
        let p = e.path();
        let (Some(stem), Ok(txt)) = (p.file_stem().and_then(|s| s.to_str()).map(String::from), std::fs::read_to_string(&p)) else { continue };
        if p.extension().and_then(|x| x.to_str()) != Some("desktop") || txt.lines().any(|l| l == "NoDisplay=true") || !txt.lines().any(|l| l == "Type=Application") || !crate::valid_app(&stem) { continue }
        let name = txt.lines().find_map(|l| l.strip_prefix("Name=")).unwrap_or(&stem).chars().take(40).collect();
        let id = slug(&stem);
        if !id.is_empty() && !res.iter().any(|a| a.id == id) { res.push(App { id, name, app: stem }) }
    }
    res.sort_by(|a, b| a.name.to_lowercase().cmp(&b.name.to_lowercase()));
    res
}

/// `.desktop` files with the WebBrowser category.
#[cfg(target_os = "linux")]
fn linux_browsers() -> Vec<Browser> {
    let mut dirs = vec![std::path::PathBuf::from("/usr/share/applications")];
    if let Some(h) = std::env::var_os("HOME") { dirs.push(std::path::Path::new(&h).join(".local/share/applications")) }
    let mut res: Vec<Browser> = vec![];
    for d in dirs {
        for e in std::fs::read_dir(d).into_iter().flatten().flatten() {
            let p = e.path();
            let (Some(stem), Ok(txt)) = (p.file_stem().and_then(|s| s.to_str()).map(String::from), std::fs::read_to_string(&p)) else { continue };
            if p.extension().and_then(|x| x.to_str()) != Some("desktop") || !txt.lines().any(|l| l.starts_with("Categories=") && l.contains("WebBrowser")) { continue }
            let name = txt.lines().find_map(|l| l.strip_prefix("Name=")).unwrap_or(&stem).to_string();
            if !res.iter().any(|b| b.exec == stem) { res.push(Browser { id: slug(&stem), name, exec: stem }) }
        }
    }
    res
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn parses_start_menu_internet() {
        let out = r#"
HKEY_LOCAL_MACHINE\SOFTWARE\Clients\StartMenuInternet\Google Chrome
    (Default)    REG_SZ    Google Chrome

HKEY_LOCAL_MACHINE\SOFTWARE\Clients\StartMenuInternet\Google Chrome\shell\open\command
    (Default)    REG_SZ    "C:\Program Files\Google\Chrome\Application\chrome.exe"

HKEY_LOCAL_MACHINE\SOFTWARE\Clients\StartMenuInternet\FIREFOX.EXE
    (Default)    REG_SZ    Firefox

HKEY_LOCAL_MACHINE\SOFTWARE\Clients\StartMenuInternet\FIREFOX.EXE\shell\open\command
    (Default)    REG_SZ    C:\Program Files\Mozilla Firefox\firefox.exe -osint

HKEY_LOCAL_MACHINE\SOFTWARE\Clients\StartMenuInternet\Broken\shell\open\command
    (Default)    REG_SZ    notabsolute.exe
"#;
        let b = parse_reg_browsers(out);
        assert_eq!(b.iter().map(|b| (b.id.as_str(), b.name.as_str(), b.exec.as_str())).collect::<Vec<_>>(),
            [("google-chrome", "Google Chrome", "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe"), ("firefox-exe", "Firefox", "C:\\Program Files\\Mozilla Firefox\\firefox.exe")]);
    }
    #[test]
    fn normalises_process_names() { assert_eq!(norm("Discord.EXE"), "discord"); }
}
