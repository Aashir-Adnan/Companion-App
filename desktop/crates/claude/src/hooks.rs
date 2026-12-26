//! Writes / removes Kön's hook entries in Claude Code's user settings (`~/.claude/settings.json`).
//! Our entries are the `http` handlers whose url ends with [`PATH`]; uninstall removes exactly those and
//! prunes groups/events/`hooks` that become empty. Everything else in the file is kept as is.
use anyhow::{anyhow, bail, Context, Result};
use serde_json::{json, Map, Value};
use std::{fs, io::Write, path::{Path, PathBuf}, time::{SystemTime, UNIX_EPOCH}};

pub const PATH: &str = "/kon-claude-hook";
/// (event, matcher). The Notification matcher keeps `idle_prompt` and friends out.
const EVENTS: &[(&str, Option<&str>)] = &[
    ("SessionStart", None), ("UserPromptSubmit", None), ("PreToolUse", None), ("PostToolUse", None),
    ("PermissionRequest", None), ("Notification", Some("permission_prompt|elicitation_dialog")),
    ("Stop", None), ("StopFailure", None), ("Interrupt", None), ("SessionEnd", None),
];

#[derive(Debug, PartialEq, Clone, Copy, serde::Serialize)]
#[serde(rename_all = "kebab-case")]
pub enum Status { NotInstalled, Installed, Outdated }

pub fn settings_path() -> Option<PathBuf> { dirs_home().map(|h| h.join(".claude").join("settings.json")) }
fn dirs_home() -> Option<PathBuf> {
    std::env::var_os(if cfg!(windows) { "USERPROFILE" } else { "HOME" }).map(PathBuf::from).filter(|p| !p.as_os_str().is_empty())
}
pub fn url(port: u16) -> String { format!("http://127.0.0.1:{port}{PATH}") }

fn read(path: &Path) -> Result<Value> {
    match fs::read_to_string(path) {
        Ok(s) if s.trim().is_empty() => Ok(json!({})),
        Ok(s) => serde_json::from_str(&s).with_context(|| format!("{} is not valid JSON; not touching it", path.display())),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(json!({})),
        Err(e) => Err(e.into()),
    }
}
fn is_ours(h: &Value) -> bool { h["type"] == "http" && h["url"].as_str().is_some_and(|u| u.ends_with(PATH)) }

pub fn status(path: &Path, port: u16, token: &str) -> Result<Status> {
    let doc = read(path)?;
    let mut ours = 0;
    let mut current = 0;
    let want = url(port);
    let auth = format!("Bearer {token}");
    for (ev, _) in EVENTS {
        for h in doc["hooks"][ev].as_array().into_iter().flatten().flat_map(|g| g["hooks"].as_array().into_iter().flatten()).filter(|h| is_ours(h)) {
            ours += 1;
            if h["url"] == want.as_str() && h["headers"]["Authorization"] == auth.as_str() { current += 1 }
        }
    }
    Ok(match (ours, current) { (0, _) => Status::NotInstalled, (n, c) if c == EVENTS.len() && n == c => Status::Installed, _ => Status::Outdated })
}

/// Removes our handlers from `doc`; returns how many.
fn strip(doc: &mut Value) -> usize {
    let mut n = 0;
    let Some(hooks) = doc.get_mut("hooks").and_then(Value::as_object_mut) else { return 0 };
    for (_, groups) in hooks.iter_mut() {
        let Some(gs) = groups.as_array_mut() else { continue };
        for g in gs.iter_mut() {
            if let Some(hs) = g.get_mut("hooks").and_then(Value::as_array_mut) {
                let before = hs.len();
                hs.retain(|h| !is_ours(h));
                n += before - hs.len();
            }
        }
        gs.retain(|g| g["hooks"].as_array().map_or(true, |h| !h.is_empty()));
    }
    hooks.retain(|_, v| v.as_array().map_or(true, |a| !a.is_empty()));
    if hooks.is_empty() { doc.as_object_mut().unwrap().remove("hooks"); }
    n
}

fn write(path: &Path, doc: &Value) -> Result<()> {
    let dir = path.parent().ok_or_else(|| anyhow!("no parent dir"))?;
    fs::create_dir_all(dir)?;
    let mut tmp = tempfile::NamedTempFile::new_in(dir)?;
    tmp.write_all(serde_json::to_string_pretty(doc)?.as_bytes())?;
    tmp.write_all(b"\n")?;
    tmp.persist(path)?; // atomic replace on the same volume
    Ok(())
}
/// Copy of the current file next to it (`settings.json.kon-backup-<unix secs>`), None if there was no file.
fn backup(path: &Path) -> Result<Option<PathBuf>> {
    if !path.exists() { return Ok(None) }
    let secs = SystemTime::now().duration_since(UNIX_EPOCH)?.as_secs();
    let b = path.with_file_name(format!("{}.kon-backup-{secs}", path.file_name().unwrap().to_string_lossy()));
    fs::copy(path, &b)?;
    Ok(Some(b))
}

/// Replace any earlier Kön entries with fresh ones for `port`/`token`. Returns the backup path (None if the file is new).
pub fn install(path: &Path, port: u16, token: &str) -> Result<Option<PathBuf>> {
    let mut doc = read(path)?;
    if !doc.is_object() { bail!("{} is not a JSON object; not touching it", path.display()) }
    if doc.get("hooks").is_some_and(|h| !h.is_object()) { bail!("\"hooks\" in {} is not an object; not touching it", path.display()) }
    let b = backup(path)?;
    strip(&mut doc);
    let hooks = doc.as_object_mut().unwrap().entry("hooks").or_insert_with(|| Value::Object(Map::new())).as_object_mut().unwrap();
    let handler = json!({"type":"http","url":url(port),"headers":{"Authorization":format!("Bearer {token}")},"timeout":2});
    for (ev, matcher) in EVENTS {
        let mut group = json!({"hooks":[handler.clone()]});
        if let Some(m) = matcher { group.as_object_mut().unwrap().insert("matcher".into(), json!(m)); }
        let arr = hooks.entry(*ev).or_insert_with(|| json!([]));
        arr.as_array_mut().ok_or_else(|| anyhow!("hooks.{ev} is not an array; not touching it"))?.push(group);
    }
    write(path, &doc)?;
    Ok(b)
}

/// Remove exactly our entries. Returns (removed, backup). No file or nothing of ours = no write, no backup.
pub fn uninstall(path: &Path) -> Result<(usize, Option<PathBuf>)> {
    let mut doc = read(path)?;
    let mut probe = doc.clone();
    if strip(&mut probe) == 0 { return Ok((0, None)) }
    let b = backup(path)?;
    let n = strip(&mut doc);
    write(path, &doc)?;
    Ok((n, b))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tmp() -> (tempfile::TempDir, PathBuf) { let d = tempfile::tempdir().unwrap(); let p = d.path().join(".claude").join("settings.json"); (d, p) }
    fn user_file() -> Value {
        json!({"model":"opus","permissions":{"allow":["Bash(ls)"]},
               "hooks":{"Stop":[{"hooks":[{"type":"command","command":"echo mine"}]}],"PreToolUse":[{"matcher":"Bash","hooks":[{"type":"command","command":"lint"}]}]}})
    }

    #[test]
    fn install_into_missing_file_then_uninstall_leaves_no_trace() {
        let (_d, p) = tmp();
        assert_eq!(status(&p, 41735, "t").unwrap(), Status::NotInstalled);
        assert_eq!(install(&p, 41735, "t").unwrap(), None);
        assert_eq!(status(&p, 41735, "t").unwrap(), Status::Installed);
        assert_eq!(status(&p, 41736, "t").unwrap(), Status::Outdated);
        assert_eq!(status(&p, 41735, "other").unwrap(), Status::Outdated);
        let doc: Value = serde_json::from_str(&fs::read_to_string(&p).unwrap()).unwrap();
        assert_eq!(doc["hooks"]["Notification"][0]["matcher"], "permission_prompt|elicitation_dialog");
        assert_eq!(doc["hooks"]["Stop"][0]["hooks"][0]["headers"]["Authorization"], "Bearer t");
        let (n, b) = uninstall(&p).unwrap();
        assert_eq!((n, b.is_some()), (EVENTS.len(), true));
        assert_eq!(serde_json::from_str::<Value>(&fs::read_to_string(&p).unwrap()).unwrap(), json!({}));
    }

    #[test]
    fn keeps_the_users_own_entries_and_backs_up() {
        let (_d, p) = tmp();
        fs::create_dir_all(p.parent().unwrap()).unwrap();
        let orig = serde_json::to_string_pretty(&user_file()).unwrap();
        fs::write(&p, &orig).unwrap();
        let b = install(&p, 1, "a").unwrap().expect("backup of the existing file");
        assert_eq!(fs::read_to_string(&b).unwrap(), orig);
        install(&p, 2, "b").unwrap(); // reinstall replaces, never duplicates
        let doc: Value = serde_json::from_str(&fs::read_to_string(&p).unwrap()).unwrap();
        assert_eq!(doc["hooks"]["Stop"].as_array().unwrap().len(), 2);
        assert_eq!(doc["hooks"]["Stop"][0]["hooks"][0]["command"], "echo mine");
        assert_eq!(doc["model"], "opus");
        assert_eq!(status(&p, 2, "b").unwrap(), Status::Installed);
        uninstall(&p).unwrap();
        assert_eq!(serde_json::from_str::<Value>(&fs::read_to_string(&p).unwrap()).unwrap(), user_file());
    }

    #[test]
    fn refuses_to_touch_files_it_cannot_understand() {
        let (_d, p) = tmp();
        fs::create_dir_all(p.parent().unwrap()).unwrap();
        for bad in ["{ not json", "[1,2]", r#"{"hooks":[]}"#, r#"{"hooks":{"Stop":{}}}"#] {
            fs::write(&p, bad).unwrap();
            assert!(install(&p, 1, "a").is_err(), "{bad}");
            assert_eq!(fs::read_to_string(&p).unwrap(), bad, "file untouched");
        }
        fs::write(&p, "{}").unwrap();
        assert_eq!(uninstall(&p).unwrap(), (0, None)); // nothing ours: no write, no backup
    }
}
