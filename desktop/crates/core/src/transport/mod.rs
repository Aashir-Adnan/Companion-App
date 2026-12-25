//! A transport turns "something a phone connects over" into byte streams for sessions.
use async_trait::async_trait;
use std::sync::Arc;
use tokio::io::{AsyncRead, AsyncWrite};

pub mod bluetooth;
pub mod tcp;
pub mod usb;

pub trait Duplex: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T: AsyncRead + AsyncWrite + Unpin + Send> Duplex for T {}
pub type Io = Box<dyn Duplex>;
/// Hand a new connection (and a label for logs) to the companion.
pub type Accept = Arc<dyn Fn(Io, String) + Send + Sync>;
/// Call once the transport is listening; the string is its address (BT MAC, host:port, ...).
pub type Ready = Arc<dyn Fn(&str) + Send + Sync>;

#[async_trait]
pub trait Transport: Send + Sync {
    fn name(&self) -> &'static str;
    /// Listen forever. Returning Err means "unavailable" (no adapter, unsupported OS); the
    /// companion retries after a delay.
    async fn serve(&self, accept: Accept, ready: Ready) -> anyhow::Result<()>;
}
