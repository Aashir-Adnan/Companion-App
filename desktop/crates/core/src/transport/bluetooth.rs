//! Bluetooth Classic RFCOMM server, service UUID `protocol::SERVICE_UUID`. One backend per OS,
//! each exposing `serve(accept, report)`: Linux = BlueZ (bluer), Windows = WinRT Rfcomm,
//! macOS = IOBluetooth. `report` states: see `State`; for Ready/Off the detail is the adapter address.
use super::*;

#[cfg(target_os = "linux")]
#[path = "bt_linux.rs"]
mod imp;
#[cfg(target_os = "windows")]
#[path = "bt_windows.rs"]
mod imp;
#[cfg(target_os = "macos")]
#[path = "bt_macos.rs"]
mod imp;
#[cfg(not(any(target_os = "linux", target_os = "windows", target_os = "macos")))]
mod imp {
    use super::*;
    pub async fn serve(_: Accept, _: Report) -> anyhow::Result<()> {
        Err(Unavailable(State::Unsupported, "Bluetooth is not supported on this OS".into()).into())
    }
}

pub struct BluetoothTransport;

#[async_trait]
impl Transport for BluetoothTransport {
    fn name(&self) -> &'static str {
        "bluetooth"
    }
    async fn serve(&self, accept: Accept, report: Report) -> anyhow::Result<()> {
        imp::serve(accept, report).await
    }
}
