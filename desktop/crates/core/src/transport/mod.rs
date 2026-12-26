//! A transport turns "something a phone connects over" into byte streams for sessions.
use async_trait::async_trait;
use std::sync::Arc;
use tokio::io::{AsyncRead, AsyncWrite};

pub mod bluetooth;
pub mod tcp;
pub mod usb;
pub mod wifi;

pub trait Duplex: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> Duplex for T {}
pub type Io = Box<dyn Duplex>;
/// Hand a new connection (and a label for logs) to the companion.
pub type Accept = Arc<dyn Fn(Io, String) + Send + Sync>;
/// Where a transport stands, for the UI. `Ready`/`Off`: detail = the transport's address (BT MAC,
/// host:port); `Off` = adapter present but radio switched off. Other states: detail = message.
/// Wi-Fi: `Off` = not listening (no paired phone, detail = message), `NoAdapter` = not on a network.
#[derive(serde::Serialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "kebab-case")]
pub enum State {
    Ready,
    Off,
    NoAdapter,
    Unsupported,
    Error,
}
/// Report a state change (callable repeatedly; unchanged reports are ignored).
pub type Report = Arc<dyn Fn(State, &str) + Send + Sync>;
/// Append a diagnostic line (shown in the UI's Bluetooth detail view and written to the log file).
pub type Log = Arc<dyn Fn(&str) + Send + Sync>;

/// Return as the `serve` error to say *why* a transport is unavailable. Any other error = `State::Error`.
#[derive(Debug)]
pub struct Unavailable(pub State, pub String);
impl std::fmt::Display for Unavailable {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.1)
    }
}
impl std::error::Error for Unavailable {}

#[async_trait]
pub trait Transport: Send + Sync {
    fn name(&self) -> &'static str;
    /// Listen forever, calling `report`. Returning Err means "unavailable" (no adapter, unsupported OS); the
    /// companion retries after a delay.
    async fn serve(&self, accept: Accept, report: Report, log: Log) -> anyhow::Result<()>;
}
