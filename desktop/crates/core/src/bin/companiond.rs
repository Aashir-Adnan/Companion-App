//! Headless companion for development: `companiond --mock --dev-tcp 41800` (Wi-Fi listener on unless `--no-lan`).
use companion_core::{Companion, Config};

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    tracing_subscriber::fmt().with_env_filter(tracing_subscriber::EnvFilter::try_from_default_env().unwrap_or_else(|_| "info".into())).init();
    let args: Vec<String> = std::env::args().collect();
    let dev_tcp = args.iter().position(|a| a == "--dev-tcp").and_then(|i| args.get(i + 1)?.parse().ok());
    let data_dir = args.iter().position(|a| a == "--data-dir").and_then(|i| args.get(i + 1)).map(Into::into).unwrap_or_else(Config::default_data_dir);
    let app = Companion::start(Config { data_dir, version: env!("CARGO_PKG_VERSION").into(), mock: args.iter().any(|a| a == "--mock"), dev_tcp, lan: (!args.iter().any(|a| a == "--no-lan")).then_some(protocol::LAN_PORT) }).await?;
    if dev_tcp.is_some() {
        println!("DEV PAIRING (paste into the Android app's dev pairing field): {}", app.dev_pairing_json()?);
    }
    tokio::signal::ctrl_c().await?;
    Ok(())
}
