use serde_json::{json, Value};
use std::{sync::Mutex, time::{Duration, Instant}};
use tokio::sync::watch;

const MAX_SESSIONS: usize = 16;
const STALE: Duration = Duration::from_secs(12 * 3600); // a crashed Claude never sends SessionEnd

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum State { Idle, Working, Waiting, Finished, Error }
impl State {
    pub fn as_str(self) -> &'static str {
        match self { State::Idle => "idle", State::Working => "working", State::Waiting => "waiting", State::Finished => "finished", State::Error => "error" }
    }
}

#[derive(Clone, Debug)]
pub struct Session { pub id: String, pub name: String, pub state: State, pub tool: Option<String>, since: Instant, seen: Instant }

pub struct Tracker { sessions: Mutex<Vec<Session>>, tx: watch::Sender<u64> }
impl Default for Tracker { fn default() -> Self { Self { sessions: Default::default(), tx: watch::channel(0).0 } } }

fn clip(s: &str, n: usize) -> String { s.chars().filter(|c| !c.is_control()).take(n).collect() }
/// Last path component of a Windows or Unix path.
fn folder(cwd: &str) -> String { clip(cwd.trim_end_matches(['/', '\\']).rsplit(['/', '\\']).next().unwrap_or(""), 60) }

impl Tracker {
    pub fn subscribe(&self) -> watch::Receiver<u64> { self.tx.subscribe() }
    pub fn len(&self) -> usize { self.sessions.lock().unwrap().len() }
    pub fn is_empty(&self) -> bool { self.len() == 0 }

    /// Fold one hook payload in. Returns false when it carried nothing we track.
    pub fn apply(&self, p: &Value) -> bool {
        let (Some(ev), Some(id)) = (p["hook_event_name"].as_str(), p["session_id"].as_str()) else { return false };
        let id = clip(id, 64);
        let tool = || p["tool_name"].as_str().map(|t| clip(t, 40)).filter(|t| !t.is_empty());
        let (state, tool) = match ev {
            "SessionStart" | "Interrupt" => (Some(State::Idle), None),
            "UserPromptSubmit" => (Some(State::Working), None),
            "PreToolUse" | "PostToolUse" => (Some(State::Working), tool()),
            "PermissionRequest" => (Some(State::Waiting), tool()),
            "Notification" if matches!(p["notification_type"].as_str(), Some("permission_prompt" | "elicitation_dialog")) => (Some(State::Waiting), None),
            "Stop" => (Some(State::Finished), None),
            "StopFailure" => (Some(State::Error), None),
            "SessionEnd" => (None, None),
            _ => return false,
        };
        let now = Instant::now();
        let mut ss = self.sessions.lock().unwrap();
        ss.retain(|s| now.duration_since(s.seen) < STALE);
        let pos = ss.iter().position(|s| s.id == id);
        match (state, pos) {
            (None, Some(i)) => { ss.remove(i); }
            (None, None) => return false,
            (Some(st), pos) => {
                let name = p["cwd"].as_str().map(folder).filter(|n| !n.is_empty());
                let s = match pos {
                    Some(i) => &mut ss[i],
                    None => {
                        if ss.len() >= MAX_SESSIONS { ss.remove(0); }
                        ss.push(Session { id, name: name.clone().unwrap_or_else(|| "Claude Code".into()), state: st, tool: None, since: now, seen: now });
                        ss.last_mut().unwrap()
                    }
                };
                s.seen = now;
                if let Some(n) = name { s.name = n; }
                // same state again (e.g. the next PreToolUse): refresh the tool, keep the clock
                if s.state != st { s.state = st; s.since = now; }
                s.tool = if st == State::Working || st == State::Waiting { tool } else { None };
            }
        }
        drop(ss);
        self.tx.send_modify(|n| *n += 1);
        true
    }

    /// `{"type":"state","sessions":[{id,name,state,tool,ageMs}]}`. ageMs (not a timestamp) so phone and PC clocks need not agree.
    pub fn snapshot(&self) -> Value {
        let now = Instant::now();
        let ss: Vec<Value> = self.sessions.lock().unwrap().iter()
            .map(|s| json!({"id":s.id,"name":s.name,"state":s.state.as_str(),"tool":s.tool,"ageMs":now.duration_since(s.since).as_millis() as u64}))
            .collect();
        json!({"type":"state","sessions":ss})
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn ev(e: &str, extra: Value) -> Value {
        let mut v = json!({"hook_event_name":e,"session_id":"s1","cwd":"C:\\work\\Companion-App\\"});
        v.as_object_mut().unwrap().extend(extra.as_object().unwrap().clone());
        v
    }
    fn state(t: &Tracker) -> Value { t.snapshot()["sessions"][0].clone() }

    #[test]
    fn follows_a_task_and_drops_content() {
        let t = Tracker::default();
        assert!(t.snapshot()["sessions"].as_array().unwrap().is_empty());
        t.apply(&ev("SessionStart", json!({"source":"startup"})));
        assert_eq!((state(&t)["state"].clone(), state(&t)["name"].clone()), (json!("idle"), json!("Companion-App")));
        t.apply(&ev("UserPromptSubmit", json!({"prompt":"SECRET prompt"})));
        t.apply(&ev("PreToolUse", json!({"tool_name":"Edit","tool_input":{"content":"SECRET file"}})));
        assert_eq!((state(&t)["state"].clone(), state(&t)["tool"].clone()), (json!("working"), json!("Edit")));
        t.apply(&ev("PermissionRequest", json!({"tool_name":"Bash"})));
        assert_eq!(state(&t)["state"], "waiting");
        t.apply(&ev("PostToolUse", json!({"tool_name":"Bash","tool_response":"SECRET out"})));
        t.apply(&ev("Stop", json!({"last_assistant_message":"SECRET reply"})));
        let s = state(&t);
        assert_eq!((s["state"].clone(), s["tool"].clone()), (json!("finished"), Value::Null));
        assert!(!t.snapshot().to_string().contains("SECRET"));
        t.apply(&ev("SessionEnd", json!({"reason":"other"})));
        assert!(t.is_empty());
    }

    #[test]
    fn notification_types_and_unknowns() {
        let t = Tracker::default();
        assert!(!t.apply(&ev("Notification", json!({"notification_type":"idle_prompt"}))) && t.is_empty());
        t.apply(&ev("Notification", json!({"notification_type":"permission_prompt"})));
        assert_eq!(state(&t)["state"], "waiting");
        assert!(!t.apply(&json!({"hook_event_name":"Nope","session_id":"x"})));
        assert!(!t.apply(&json!({"hook_event_name":"Stop"}))); // no session id
        assert!(!t.apply(&ev("SessionEnd", json!({"session_id":"unknown"}))));
        t.apply(&ev("StopFailure", json!({})));
        assert_eq!(state(&t)["state"], "error");
    }

    #[test]
    fn two_sessions_and_cap() {
        let t = Tracker::default();
        t.apply(&ev("UserPromptSubmit", json!({})));
        t.apply(&ev("UserPromptSubmit", json!({"session_id":"s2","cwd":"/home/a/site"})));
        assert_eq!(t.len(), 2);
        for i in 0..40 { t.apply(&ev("UserPromptSubmit", json!({"session_id":format!("x{i}")}))); }
        assert_eq!(t.len(), MAX_SESSIONS);
    }
}
