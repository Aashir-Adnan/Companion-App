#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
use companion_core::{Companion, Config};
use serde::Serialize;
use std::sync::{Arc, Mutex};
use tauri::{
    menu::{Menu, MenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Emitter, Manager, State,
};
use tauri_plugin_autostart::{MacosLauncher, ManagerExt};
use tauri_plugin_updater::{Update, UpdaterExt};

/// GitHub repo that publishes releases. Replace once; the updater manifest URL derives from it.
const REPO: &str = "Aashir-Adnan/Companion-App";
/// Signing public key lives in tauri.conf.json (`plugins.updater.pubkey`); see desktop/README.md.
const UPDATE_EVERY: std::time::Duration = std::time::Duration::from_secs(6 * 3600);

struct App {
    core: Arc<Companion>,
    update: Mutex<Option<Update>>,
}

#[derive(Serialize, Clone)]
struct UpdateInfo {
    version: String,
}

fn err(e: impl std::fmt::Display) -> String {
    e.to_string()
}

#[tauri::command]
fn get_state(s: State<App>) -> companion_core::UiState {
    s.core.state()
}
#[tauri::command]
fn start_pairing(s: State<App>) -> Result<serde_json::Value, String> {
    serde_json::to_value(s.core.begin_pairing().map_err(err)?).map_err(err)
}
#[tauri::command]
fn forget_phone(s: State<App>, id: String) -> Result<(), String> {
    s.core.forget(&id).map_err(err)
}
#[tauri::command]
fn get_autostart(app: AppHandle) -> bool {
    app.autolaunch().is_enabled().unwrap_or(false)
}
#[tauri::command]
fn set_autostart(app: AppHandle, on: bool) -> Result<(), String> {
    let a = app.autolaunch();
    if on { a.enable() } else { a.disable() }.map_err(err)
}
#[tauri::command]
async fn install_update(app: AppHandle, s: State<'_, App>) -> Result<(), String> {
    let u = s.update.lock().unwrap().take().ok_or("no update")?;
    u.download_and_install(|_, _| {}, || {}).await.map_err(err)?;
    app.restart()
}

async fn check_update(app: &AppHandle) -> Result<(), Box<dyn std::error::Error>> {
    let url = format!("https://github.com/{REPO}/releases/latest/download/latest.json").parse()?;
    if let Some(u) = app.updater_builder().endpoints(vec![url])?.build()?.check().await? {
        let info = UpdateInfo { version: u.version.clone() };
        *app.state::<App>().update.lock().unwrap() = Some(u);
        app.emit("update", info)?;
    }
    Ok(())
}

fn show(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

fn main() {
    tracing_subscriber::fmt().with_env_filter(tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into())).init();
    let args: Vec<String> = std::env::args().collect();
    let mock = args.iter().any(|a| a == "--mock");
    let dev_tcp = args.iter().position(|a| a == "--dev-tcp").and_then(|i| args.get(i + 1)?.parse().ok());
    let minimized = args.iter().any(|a| a == "--minimized");

    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| show(app)))
        .plugin(tauri_plugin_autostart::init(MacosLauncher::LaunchAgent, Some(vec!["--minimized"])))
        .plugin(tauri_plugin_updater::Builder::new().build())
        .invoke_handler(tauri::generate_handler![get_state, start_pairing, forget_phone, get_autostart, set_autostart, install_update])
        .on_window_event(|w, e| {
            // close = hide to tray; Quit lives in the tray menu
            if let tauri::WindowEvent::CloseRequested { api, .. } = e {
                api.prevent_close();
                let _ = w.hide();
            }
        })
        .setup(move |app| {
            let data_dir = app.path().app_data_dir()?;
            let core = tauri::async_runtime::block_on(Companion::start(Config { data_dir, version: env!("CARGO_PKG_VERSION").into(), mock, dev_tcp }))?;
            if dev_tcp.is_some() {
                println!("DEV PAIRING: {}", core.dev_pairing_json()?);
            }
            let mut rx = core.subscribe();
            app.manage(App { core: core.clone(), update: Mutex::new(None) });

            let h = app.handle().clone();
            tauri::async_runtime::spawn(async move {
                while rx.changed().await.is_ok() {
                    let _ = h.emit("state", core.state());
                }
            });
            let h = app.handle().clone();
            tauri::async_runtime::spawn(async move {
                loop {
                    if let Err(e) = check_update(&h).await {
                        tracing::info!("update check failed: {e}"); // offline / no release yet: stay quiet
                    }
                    tokio::time::sleep(UPDATE_EVERY).await;
                }
            });

            let menu = Menu::with_items(app, &[&MenuItem::with_id(app, "open", "Open Companion", true, None::<&str>)?, &MenuItem::with_id(app, "quit", "Quit", true, None::<&str>)?])?;
            TrayIconBuilder::new()
                .icon(tauri::image::Image::from_bytes(include_bytes!("../icons/tray.png"))?)
                .tooltip("Companion App")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, e| match e.id.as_ref() {
                    "open" => show(app),
                    _ => app.exit(0),
                })
                .on_tray_icon_event(|t, e| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                        show(t.app_handle());
                    }
                })
                .build(app)?;
            if !minimized {
                show(app.handle());
            }
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running Companion App");
}
