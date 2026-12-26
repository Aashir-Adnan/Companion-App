#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]
use companion_core::{Companion, Config};
use serde::Serialize;
use std::sync::{Arc, Mutex};
use tauri::{
    menu::{Menu, MenuItem, PredefinedMenuItem},
    tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent},
    AppHandle, Emitter, Manager, State,
};
use tauri_plugin_autostart::{MacosLauncher, ManagerExt};
use tauri_plugin_updater::{Update, UpdaterExt};

/// GitHub repo that publishes releases. Replace once; the updater manifest URL derives from it.
const REPO: &str = "Aashir-Adnan/Kon";
/// Signing public key lives in tauri.conf.json (`plugins.updater.pubkey`); see desktop/README.md.
const UPDATE_EVERY: std::time::Duration = std::time::Duration::from_secs(6 * 3600);

struct App {
    core: Arc<Companion>,
    log_dir: Option<std::path::PathBuf>,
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
/// `confirmed` is true only after the user pressed Install in the confirmation panel that names the file.
#[tauri::command]
fn claude_install(s: State<App>, confirmed: bool) -> Result<Option<String>, String> {
    if !confirmed { return Err("not confirmed".into()) }
    s.core.claude_install().map_err(err)
}
#[tauri::command]
fn claude_uninstall(s: State<App>, confirmed: bool) -> Result<usize, String> {
    if !confirmed { return Err("not confirmed".into()) }
    s.core.claude_uninstall().map_err(err)
}
#[tauri::command]
fn launch_get(s: State<App>) -> serde_json::Value {
    serde_json::json!({"config": s.core.launch.config(), "browsers": s.core.launch.browsers()})
}
#[tauri::command]
fn launch_set_browser(s: State<App>, id: Option<String>) -> Result<(), String> {
    s.core.launch.set_browser(id)
}
#[tauri::command]
fn launch_set_jam(s: State<App>, url: Option<String>) -> Result<(), String> {
    s.core.launch.set_jam(url)
}
#[tauri::command]
fn launch_set_in_preset(s: State<App>, preset: String, launcher: String, on: bool) -> Result<(), String> {
    s.core.launch.set_in_preset(&preset, &launcher, on)
}
#[tauri::command]
fn launch_add_exe(s: State<App>, name: String, path: String) -> Result<(), String> {
    s.core.launch.add_exe(&name, &path)
}
#[tauri::command]
fn launch_remove(s: State<App>, id: String) -> Result<(), String> {
    s.core.launch.remove(&id)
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

/// Returns the new version if one is available (also emits "update" so the banner shows).
async fn check_update(app: &AppHandle) -> Result<Option<String>, Box<dyn std::error::Error>> {
    let url = format!("https://github.com/{REPO}/releases/latest/download/latest.json").parse()?;
    if let Some(u) = app.updater_builder().endpoints(vec![url])?.build()?.check().await? {
        let info = UpdateInfo { version: u.version.clone() };
        *app.state::<App>().update.lock().unwrap() = Some(u);
        app.emit("update", info.clone())?;
        refresh_tray(app);
        return Ok(Some(info.version));
    }
    Ok(None)
}
#[tauri::command]
async fn check_update_now(app: AppHandle) -> Result<Option<String>, String> {
    check_update(&app).await.map_err(err)
}

struct Tray {
    sd: MenuItem<tauri::Wry>,
    bt: MenuItem<tauri::Wry>,
    phones: MenuItem<tauri::Wry>,
    update: MenuItem<tauri::Wry>,
}
fn refresh_tray(app: &AppHandle) {
    let (Some(a), Some(t)) = (app.try_state::<App>(), app.try_state::<Tray>()) else { return };
    let s = a.core.state();
    let _ = t.sd.set_text(match s.sounddeck.as_str() {
        "connected" => "SoundDeck: connected",
        "disabled" => "SoundDeck: External control is off",
        _ => "SoundDeck: not running",
    });
    let bt = s.transports.iter().find(|x| x.name == "bluetooth");
    let _ = t.bt.set_text(match bt.map(|x| x.state) {
        Some(companion_core::transport::State::Ready) => "Bluetooth ready",
        Some(companion_core::transport::State::Off) => "Bluetooth is off",
        Some(companion_core::transport::State::NoAdapter) => "No Bluetooth adapter",
        Some(companion_core::transport::State::Unsupported) => "Bluetooth not supported",
        Some(companion_core::transport::State::Error) => "Bluetooth error",
        None => "Bluetooth starting…",
    });
    let on = s.phones.iter().filter(|p| p.connected).count();
    let _ = t.phones.set_text(format!("{} paired · {} connected", s.phones.len(), on));
    let v = a.update.lock().unwrap().as_ref().map(|u| u.version.clone());
    let _ = t.update.set_enabled(v.is_some());
    let _ = t.update.set_text(v.map(|v| format!("Update to v{v}")).unwrap_or_else(|| "No update".into()));
}

fn show(app: &AppHandle) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.show();
        let _ = w.unminimize();
        let _ = w.set_focus();
    }
}

/// Logical window size that fits the monitor work area (taskbar excluded): configured size, shrunk when the
/// screen is smaller (e.g. 1366x768 at 125%), never below a usable floor. `work` is physical px, `scale` the DPI factor.
fn fit_size(want: (f64, f64), work: (u32, u32), scale: f64) -> (f64, f64) {
    const MARGIN: f64 = 16.0; // logical px kept free around the window
    const FLOOR: (f64, f64) = (360.0, 480.0);
    let avail = |px: u32| px as f64 / scale.max(0.1) - MARGIN;
    (want.0.min(avail(work.0)).max(FLOOR.0), want.1.min(avail(work.1)).max(FLOOR.1))
}

/// Clamp the main window to its monitor's work area (DPI-aware) and re-center it.
fn fit_to_screen(w: &tauri::WebviewWindow) -> tauri::Result<()> {
    let Some(m) = w.current_monitor()?.or(w.primary_monitor()?) else { return Ok(()) };
    let scale = m.scale_factor();
    let cur = w.inner_size()?.to_logical::<f64>(scale);
    let wa = m.work_area().size;
    let (fw, fh) = fit_size((cur.width, cur.height), (wa.width, wa.height), scale);
    if (fw, fh) != (cur.width, cur.height) {
        w.set_size(tauri::LogicalSize::new(fw, fh))?;
        w.center()?;
    }
    Ok(())
}

/// Log to stderr and to a rolling file (daily, last 7 kept) in the app log dir; returns that dir.
fn init_logging(app: &tauri::App) -> Option<std::path::PathBuf> {
    use tracing_subscriber::fmt::writer::MakeWriterExt;
    let dir = app.path().app_log_dir().ok()?;
    let file = tracing_appender::rolling::RollingFileAppender::builder()
        .rotation(tracing_appender::rolling::Rotation::DAILY)
        .filename_prefix("companion")
        .filename_suffix("log")
        .max_log_files(7)
        .build(&dir);
    let filter = tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into());
    let b = tracing_subscriber::fmt().with_env_filter(filter).with_ansi(false);
    match file {
        Ok(f) => b.with_writer(std::io::stderr.and(f)).init(),
        Err(_) => b.init(),
    }
    Some(dir)
}

#[tauri::command]
fn open_log_folder(s: State<App>) -> Result<(), String> {
    let dir = s.log_dir.clone().ok_or("no log folder")?;
    let _ = std::fs::create_dir_all(&dir);
    let opener = if cfg!(windows) { "explorer" } else if cfg!(target_os = "macos") { "open" } else { "xdg-open" };
    std::process::Command::new(opener).arg(&dir).spawn().map(|_| ()).map_err(err)
}

/// QR of the releases page (the Android APK is attached to each release): guide step 1.
/// One-click "allow Kön on private networks": UAC prompt, then the same rule the installer adds.
#[tauri::command]
async fn fix_firewall(s: State<'_, App>) -> Result<companion_core::firewall::Firewall, String> {
    let f = tauri::async_runtime::spawn_blocking(companion_core::firewall::fix).await.map_err(err)?.map_err(err)?;
    s.core.set_firewall(f);
    Ok(f)
}
/// Windows network settings (where a Public network can be set to Private); Kön never changes it itself.
#[tauri::command]
fn open_network_settings() -> Result<(), String> {
    if !cfg!(windows) {
        return Err("only on Windows".into());
    }
    std::process::Command::new("cmd").args(["/C", "start", "", "ms-settings:network-status"]).spawn().map(|_| ()).map_err(err)
}
#[tauri::command]
fn app_qr() -> Result<String, String> {
    companion_core::qr_svg(&format!("https://github.com/{REPO}/releases/latest")).map_err(err)
}
#[tauri::command]
fn open_bt_settings() -> Result<(), String> {
    let mut c = if cfg!(windows) {
        let mut c = std::process::Command::new("cmd");
        c.args(["/C", "start", "", "ms-settings:bluetooth"]);
        c
    } else if cfg!(target_os = "macos") {
        let mut c = std::process::Command::new("open");
        c.arg("x-apple.systempreferences:com.apple.BluetoothSettings");
        c
    } else {
        return Err("no system Bluetooth settings link on this OS".into());
    };
    c.spawn().map(|_| ()).map_err(err)
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mock = args.iter().any(|a| a == "--mock");
    let dev_tcp = args.iter().position(|a| a == "--dev-tcp").and_then(|i| args.get(i + 1)?.parse().ok());
    let minimized = args.iter().any(|a| a == "--minimized");

    tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _, _| show(app)))
        .plugin(tauri_plugin_autostart::init(MacosLauncher::LaunchAgent, Some(vec!["--minimized"])))
        .plugin(tauri_plugin_updater::Builder::new().build())
        .invoke_handler(tauri::generate_handler![get_state, claude_install, claude_uninstall, launch_get, launch_set_browser, launch_set_jam, launch_set_in_preset, launch_add_exe, launch_remove, start_pairing, forget_phone, get_autostart, set_autostart, install_update, check_update_now, open_log_folder, open_bt_settings, app_qr, fix_firewall, open_network_settings])
        .on_window_event(|w, e| {
            // close = hide to tray; Quit lives in the tray menu
            if let tauri::WindowEvent::CloseRequested { api, .. } = e {
                api.prevent_close();
                let _ = w.hide();
            }
        })
        .setup(move |app| {
            let log_dir = init_logging(app);
            tracing::info!("Companion App {} starting", env!("CARGO_PKG_VERSION"));
            let data_dir = app.path().app_data_dir()?;
            let core = tauri::async_runtime::block_on(Companion::start(Config { data_dir, version: env!("CARGO_PKG_VERSION").into(), mock, dev_tcp, lan: Some(protocol::LAN_PORT) }))?;
            if dev_tcp.is_some() {
                println!("DEV PAIRING: {}", core.dev_pairing_json()?);
            }
            let mut rx = core.subscribe();
            app.manage(App { core: core.clone(), log_dir, update: Mutex::new(None) });

            let h = app.handle().clone();
            tauri::async_runtime::spawn(async move {
                while rx.changed().await.is_ok() {
                    let _ = h.emit("state", core.state());
                    refresh_tray(&h);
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

            let st = |id: &str, t: &str, on: bool| MenuItem::with_id(app, id, t, on, None::<&str>);
            let tray = Tray { sd: st("sd", "SoundDeck", false)?, bt: st("bt", "Bluetooth", false)?, phones: st("phones", "0 paired", false)?, update: st("update", "No update", false)? };
            let menu = Menu::with_items(
                app,
                &[&st("open", "Open Kön", true)?, &st("pair", "Pair phone", true)?, &PredefinedMenuItem::separator(app)?, &tray.sd, &tray.bt, &tray.phones, &PredefinedMenuItem::separator(app)?, &tray.update, &PredefinedMenuItem::separator(app)?, &st("quit", "Quit", true)?],
            )?;
            app.manage(tray);
            refresh_tray(app.handle());
            TrayIconBuilder::new()
                .icon(tauri::image::Image::from_bytes(include_bytes!("../icons/tray.png"))?)
                .tooltip("Kön")
                .menu(&menu)
                .show_menu_on_left_click(false)
                .on_menu_event(|app, e| match e.id.as_ref() {
                    "open" => show(app),
                    "pair" => {
                        show(app);
                        let _ = app.emit("open-pair", ());
                    }
                    "update" => {
                        show(app); // banner is already up
                    }
                    _ => app.exit(0),
                })
                .on_tray_icon_event(|t, e| {
                    if let TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } = e {
                        show(t.app_handle());
                    }
                })
                .build(app)?;
            if let Some(w) = app.get_webview_window("main") {
                if let Err(e) = fit_to_screen(&w) {
                    tracing::info!("window fit skipped: {e}");
                }
            }
            if !minimized {
                show(app.handle());
            }
            Ok(())
        })
        .run(tauri::generate_context!())
        .expect("error while running Kön");
}

#[cfg(test)]
mod tests {
    use super::fit_size;

    #[test]
    fn fits_small_screens_only() {
        assert_eq!(fit_size((420.0, 640.0), (1920, 1040), 1.0), (420.0, 640.0)); // 1080p 100%
        assert_eq!(fit_size((420.0, 640.0), (1920, 1032), 1.5), (420.0, 640.0)); // 1080p 150%: 688 avail - 16
        assert_eq!(fit_size((420.0, 640.0), (1366, 728), 1.25), (420.0, 566.4)); // 768p 125%: 582.4 - 16
        assert_eq!(fit_size((420.0, 640.0), (640, 600), 2.0), (360.0, 480.0)); // tiny: floor
    }
}
