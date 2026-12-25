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
    pub async fn serve(_: Accept, _: Report, _: Log) -> anyhow::Result<()> {
        Err(Unavailable(State::Unsupported, "Bluetooth is not supported on this OS".into()).into())
    }
}

pub struct BluetoothTransport;

/// 48-bit Bluetooth address (as WinRT gives it, a u64) -> "AA:BB:CC:DD:EE:FF".
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn fmt_addr(a: u64) -> String {
    (0..6).rev().map(|i| format!("{:02X}", (a >> (i * 8)) & 0xff)).collect::<Vec<_>>().join(":")
}

/// SDP data element for the ServiceName attribute (id 0x0100): text string, 1-byte length
/// (type byte (4<<3)|5 = 0x25), exactly what Microsoft's RfcommChat sample writes.
#[cfg_attr(not(target_os = "windows"), allow(dead_code))]
fn sdp_text(s: &str) -> Vec<u8> {
    assert!(s.len() < 256);
    [&[0x25, s.len() as u8][..], s.as_bytes()].concat()
}

#[cfg(test)]
mod tests {
    #[test]
    fn address_and_sdp_encoding() {
        assert_eq!(super::fmt_addr(0xC42360DB44B1), "C4:23:60:DB:44:B1");
        assert_eq!(super::fmt_addr(0x0000000000AB), "00:00:00:00:00:AB");
        assert_eq!(super::sdp_text("Hi"), vec![0x25, 2, b'H', b'i']);
    }
}

#[async_trait]
impl Transport for BluetoothTransport {
    fn name(&self) -> &'static str {
        "bluetooth"
    }
    async fn serve(&self, accept: Accept, report: Report, log: Log) -> anyhow::Result<()> {
        imp::serve(accept, report, log).await
    }
}
