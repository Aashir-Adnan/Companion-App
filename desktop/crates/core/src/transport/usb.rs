//! USB (Android Open Accessory) transport: INTERFACE ONLY. A separate task owns the real code.
//!
//! Contract for the implementer: put the accessory's bulk IN/OUT endpoints behind one
//! `AsyncRead + AsyncWrite` value (`Io`) per attached phone and call `accept(io, "usb <serial>")`;
//! the same framing/handshake then runs unchanged. Call `report(State::Ready, "usb")` once libusb is up.
use super::*;

pub struct UsbAoaTransport;

#[async_trait]
impl Transport for UsbAoaTransport {
    fn name(&self) -> &'static str {
        "usb"
    }
    async fn serve(&self, _accept: Accept, _report: Report, _log: Log) -> anyhow::Result<()> {
        // TODO(usb-aoa task): enumerate devices, switch to accessory mode, bridge bulk endpoints.
        Err(Unavailable(State::Unsupported, "USB is not implemented yet".into()).into())
    }
}
