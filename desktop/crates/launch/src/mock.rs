//! Records what would be opened; for tests and `--mock`.
use crate::{App, Backend, Browser, Open};
use async_trait::async_trait;
use std::sync::{Arc, Mutex};

#[derive(Default)]
pub struct Mock { opened: Mutex<Vec<String>>, running: Mutex<Vec<String>>, failing: Mutex<Vec<String>> }
impl Mock {
    pub fn new() -> Arc<Self> { Arc::new(Self::default()) }
    pub fn opened(&self) -> Vec<String> { self.opened.lock().unwrap().clone() }
    pub fn set_running(&self, p: &str) { self.running.lock().unwrap().push(p.to_lowercase()) }
    /// Opening anything whose description contains `s` fails.
    pub fn fail(&self, s: &str) { self.failing.lock().unwrap().push(s.into()) }
}
#[async_trait]
impl Backend for Mock {
    fn browsers(&self) -> Vec<Browser> { vec![Browser { id: "mockfox".into(), name: "Mock Fox".into(), exec: "mockfox".into() }] }
    fn apps(&self) -> Vec<App> { vec![App { id: "notes".into(), name: "Notes".into(), app: "C:\\Menu\\Notes.lnk".into() }] }
    async fn running(&self, p: &str) -> bool { self.running.lock().unwrap().contains(&crate::sys::norm(p)) }
    async fn open(&self, w: &Open) -> Result<(), String> {
        let d = match w { Open::Exe { path, .. } => format!("exe:{path}"), Open::Uri(u) => format!("uri:{u}"), Open::App(a) => format!("app:{a}"), Open::Browser { browser, url } => format!("browser:{}:{}", browser.id, url.clone().unwrap_or_default()) };
        if self.failing.lock().unwrap().iter().any(|f| d.contains(f.as_str())) { return Err("mock failure".into()) }
        self.opened.lock().unwrap().push(d);
        Ok(())
    }
}
