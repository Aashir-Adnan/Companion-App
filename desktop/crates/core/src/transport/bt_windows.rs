//! Windows RFCOMM server via WinRT (Windows.Devices.Bluetooth.Rfcomm + StreamSocketListener).
//! Compiles for Windows targets; NOT run on real Windows yet (written and type-checked on Linux).
use super::*;
use std::time::Duration;
use tokio::{io::{duplex, AsyncReadExt, AsyncWriteExt}, sync::mpsc};
use windows::{
    core::GUID,
    Devices::{
        Bluetooth::{Rfcomm::{RfcommServiceId, RfcommServiceProvider}, BluetoothAdapter},
        Radios::RadioState,
    },
    Foundation::TypedEventHandler,
    Networking::Sockets::{SocketProtectionLevel, StreamSocket, StreamSocketListener, StreamSocketListenerConnectionReceivedEventArgs},
    Storage::Streams::{Buffer, DataReader, DataWriter, InputStreamOptions},
};

fn fmt_addr(a: u64) -> String {
    (0..6).rev().map(|i| format!("{:02X}", (a >> (i * 8)) & 0xff)).collect::<Vec<_>>().join(":")
}
fn fail(what: &str, e: windows::core::Error) -> anyhow::Error {
    Unavailable(State::Error, format!("{what}: {e}")).into()
}

async fn radio_on(adapter: &BluetoothAdapter) -> anyhow::Result<bool> {
    let radio = adapter.GetRadioAsync().map_err(|e| fail("radio", e))?.await.map_err(|e| fail("radio", e))?;
    Ok(radio.State().map_err(|e| fail("radio", e))? == RadioState::On)
}

pub async fn serve(accept: Accept, report: Report) -> anyhow::Result<()> {
    let adapter = match BluetoothAdapter::GetDefaultAsync().map_err(|e| fail("adapter", e))?.await {
        Ok(a) => a,
        // WinRT returns null when there is no Bluetooth adapter
        Err(_) => return Err(Unavailable(State::NoAdapter, "No Bluetooth adapter found".into()).into()),
    };
    if !adapter.IsClassicSupported().unwrap_or(true) {
        return Err(Unavailable(State::Unsupported, "This Bluetooth adapter does not support Bluetooth Classic".into()).into());
    }
    let addr = fmt_addr(adapter.BluetoothAddress().map_err(|e| fail("address", e))?);

    let uuid = u128::from_str_radix(&protocol::SERVICE_UUID.replace('-', ""), 16)?;
    let id = RfcommServiceId::FromUuid(GUID::from_u128(uuid)).map_err(|e| fail("service id", e))?;
    let provider = RfcommServiceProvider::CreateAsync(&id).map_err(|e| fail("service", e))?.await.map_err(|e| fail("service", e))?;
    let listener = StreamSocketListener::new().map_err(|e| fail("listener", e))?;
    let (tx, mut rx) = mpsc::unbounded_channel::<StreamSocket>();
    listener
        .ConnectionReceived(&TypedEventHandler::new(move |_, args: windows::core::Ref<StreamSocketListenerConnectionReceivedEventArgs>| {
            if let Some(a) = args.as_ref() {
                let _ = tx.send(a.Socket()?);
            }
            Ok(())
        }))
        .map_err(|e| fail("listener", e))?;
    let name = provider.ServiceId().and_then(|i| i.AsString()).map_err(|e| fail("service id", e))?;
    // Our HMAC handshake authenticates the phone, so do not demand Windows pairing UI beyond encryption.
    listener
        .BindServiceNameWithProtectionLevelAsync(&name, SocketProtectionLevel::BluetoothEncryptionAllowNullAuthentication)
        .map_err(|e| fail("bind", e))?
        .await
        .map_err(|e| fail("bind", e))?;
    provider.StartAdvertising(&listener).map_err(|e| fail("advertise", e))?;

    let mut tick = tokio::time::interval(Duration::from_secs(3));
    loop {
        tokio::select! {
            _ = tick.tick() => report(if radio_on(&adapter).await? { State::Ready } else { State::Off }, &addr),
            s = rx.recv() => {
                let Some(sock) = s else { return Err(Unavailable(State::Error, "listener closed".into()).into()) };
                let label = format!("bt {}", sock.Information().and_then(|i| i.RemoteHostName()).and_then(|h| h.DisplayName()).map(|n| n.to_string()).unwrap_or_default());
                let (a, b) = duplex(64 * 1024);
                accept(Box::new(a), label);
                // WinRT async futures are not Send: give each connection its own small runtime thread.
                std::thread::spawn(move || {
                    let rt = tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap();
                    if let Err(e) = rt.block_on(bridge(&sock, b)) {
                        tracing::debug!("bt bridge ended: {e}");
                    }
                    let _ = sock.Close();
                });
            }
        }
    }
}

/// Pump bytes between the WinRT socket streams and the in-memory pipe handed to the session.
async fn bridge(sock: &StreamSocket, pipe: tokio::io::DuplexStream) -> windows::core::Result<()> {
    let (input, output) = (sock.InputStream()?, sock.OutputStream()?);
    let (mut from_session, mut to_session) = tokio::io::split(pipe);
    let rx = async {
        loop {
            let buf = Buffer::Create(4096)?;
            let got = input.ReadAsync(&buf, 4096, InputStreamOptions::Partial)?.await?;
            let n = got.Length()? as usize;
            if n == 0 {
                return Ok::<(), windows::core::Error>(());
            }
            let mut v = vec![0u8; n];
            DataReader::FromBuffer(&got)?.ReadBytes(&mut v)?;
            if to_session.write_all(&v).await.is_err() {
                return Ok(());
            }
        }
    };
    let tx = async {
        let mut tmp = [0u8; 4096];
        loop {
            let n = from_session.read(&mut tmp).await.unwrap_or(0);
            if n == 0 {
                return Ok::<(), windows::core::Error>(());
            }
            let w = DataWriter::new()?;
            w.WriteBytes(&tmp[..n])?;
            output.WriteAsync(&w.DetachBuffer()?)?.await?;
            output.FlushAsync()?.await?;
        }
    };
    tokio::select! { r = rx => r, r = tx => r }
}

#[cfg(test)]
mod tests {
    #[test]
    fn address_format() {
        assert_eq!(super::fmt_addr(0xC42360DB44B1), "C4:23:60:DB:44:B1");
    }
}
