//! Bluetooth Classic RFCOMM server, service UUID `protocol::SERVICE_UUID`.
//! Linux: BlueZ via `bluer` (implemented). Windows/macOS: STUB, see TODOs.
use super::*;

pub struct BluetoothTransport;

#[cfg(target_os = "linux")]
#[async_trait]
impl Transport for BluetoothTransport {
    fn name(&self) -> &'static str {
        "bluetooth"
    }
    async fn serve(&self, accept: Accept, ready: Ready) -> anyhow::Result<()> {
        use bluer::rfcomm::{Profile, ProfileHandle, Role};
        use futures_util::StreamExt;
        let session = bluer::Session::new().await?;
        let adapter = session.default_adapter().await?;
        adapter.set_powered(true).await?;
        let mut h: ProfileHandle = session
            .register_profile(Profile {
                uuid: protocol::SERVICE_UUID.parse::<uuid::Uuid>()?.into(),
                name: Some("Companion App".into()),
                role: Some(Role::Server),
                require_authentication: Some(false), // our HMAC handshake authenticates; avoids a second PIN prompt
                require_authorization: Some(false),
                auto_connect: Some(false),
                ..Default::default()
            })
            .await?;
        ready(&adapter.address().await?.to_string());
        while let Some(req) = h.next().await {
            let label = format!("bt {}", req.device());
            match req.accept() {
                Ok(s) => accept(Box::new(s), label),
                Err(e) => tracing::warn!("bt accept failed: {e}"),
            }
        }
        anyhow::bail!("bluez profile closed")
    }
}

// TODO(windows): Windows.Devices.Bluetooth.Rfcomm.RfcommServiceProvider via the `windows` crate
//   (CreateAsync(RfcommServiceId::FromUuid), StreamSocketListener, BindServiceNameAsync); wrap the
//   StreamSocket in AsyncRead/AsyncWrite; ready() with the radio address from BluetoothAdapter.
// TODO(macos): IOBluetooth (IOBluetoothRFCOMMChannel + publishing an SDP service record) via
//   objc2; no maintained pure-Rust crate exists. Neither is implemented or tested here.
#[cfg(not(target_os = "linux"))]
#[async_trait]
impl Transport for BluetoothTransport {
    fn name(&self) -> &'static str {
        "bluetooth"
    }
    async fn serve(&self, _accept: Accept, _ready: Ready) -> anyhow::Result<()> {
        anyhow::bail!("Bluetooth is not implemented on this OS yet; use USB")
    }
}
