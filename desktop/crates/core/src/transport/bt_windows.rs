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

fn fail(what: &str, e: windows::core::Error) -> anyhow::Error {
    Unavailable(State::Error, format!("{what}: {e}")).into()
}

async fn radio_on(adapter: &BluetoothAdapter) -> anyhow::Result<bool> {
    let radio = adapter.GetRadioAsync().map_err(|e| fail("radio", e))?.await.map_err(|e| fail("radio", e))?;
    Ok(radio.State().map_err(|e| fail("radio", e))? == RadioState::On)
}

pub async fn serve(accept: Accept, report: Report, log: Log) -> anyhow::Result<()> {
    // Every WinRT failure goes to the diagnostics log with its HRESULT before it is returned.
    let step = |what: &str, e: windows::core::Error| {
        let err = fail(what, e);
        log(&format!("{what} FAILED: {err}"));
        err
    };
    let adapter = match BluetoothAdapter::GetDefaultAsync().map_err(|e| step("GetDefaultAsync", e))?.await {
        Ok(a) => a,
        // WinRT hands back null (an error here) when the PC has no Bluetooth adapter
        Err(e) => {
            log(&format!("GetDefaultAsync returned no adapter: {e}"));
            return Err(Unavailable(State::NoAdapter, format!("No Bluetooth adapter found ({e})")).into());
        }
    };
    if !adapter.IsClassicSupported().unwrap_or(true) {
        return Err(Unavailable(State::Unsupported, "This Bluetooth adapter does not support Bluetooth Classic".into()).into());
    }
    let addr = fmt_addr(adapter.BluetoothAddress().map_err(|e| step("BluetoothAddress", e))?);
    log(&format!("adapter {addr} (this MAC goes in the pairing QR)"));

    let uuid = u128::from_str_radix(&protocol::SERVICE_UUID.replace('-', ""), 16)?;
    let id = RfcommServiceId::FromUuid(GUID::from_u128(uuid)).map_err(|e| step("RfcommServiceId::FromUuid", e))?;
    let provider = RfcommServiceProvider::CreateAsync(&id).map_err(|e| step("RfcommServiceProvider::CreateAsync", e))?.await.map_err(|e| step("RfcommServiceProvider::CreateAsync", e))?;
    let listener = StreamSocketListener::new().map_err(|e| step("StreamSocketListener::new", e))?;
    let (tx, mut rx) = mpsc::unbounded_channel::<StreamSocket>();
    listener
        .ConnectionReceived(&TypedEventHandler::new(move |_, args: windows::core::Ref<StreamSocketListenerConnectionReceivedEventArgs>| {
            if let Some(a) = args.as_ref() {
                let _ = tx.send(a.Socket()?);
            }
            Ok(())
        }))
        .map_err(|e| step("ConnectionReceived", e))?;
    let name = provider.ServiceId().and_then(|i| i.AsString()).map_err(|e| step("ServiceId.AsString", e))?;
    // The phone connects with insecure RFCOMM and our HMAC handshake authenticates it, so we must
    // accept links that are neither bonded nor authenticated: "AllowNullAuthentication" is exactly that.
    listener
        .BindServiceNameWithProtectionLevelAsync(&name, SocketProtectionLevel::BluetoothEncryptionAllowNullAuthentication)
        .map_err(|e| step("BindServiceNameAsync", e))?
        .await
        .map_err(|e| step("BindServiceNameAsync", e))?;
    log(&format!("listener bound to service {name}"));
    // SDP ServiceName (attribute 0x100), set BEFORE advertising, as in Microsoft's RfcommChat sample.
    let w = DataWriter::new().map_err(|e| step("DataWriter", e))?;
    w.WriteBytes(&sdp_text("Companion App")).map_err(|e| step("DataWriter", e))?;
    provider
        .SdpRawAttributes()
        .and_then(|m| m.Insert(0x100, &w.DetachBuffer()?))
        .map_err(|e| step("SdpRawAttributes", e))?;
    // `true` = make the radio discoverable/connectable while advertising (the sample does the same):
    // without it Windows may not answer a phone that is not bonded to this PC.
    provider.StartAdvertisingWithRadioDiscoverability(&listener, true).map_err(|e| step("StartAdvertising", e))?;
    log("advertising SDP record, waiting for the phone");

    let mut tick = tokio::time::interval(Duration::from_secs(3));
    loop {
        tokio::select! {
            _ = tick.tick() => match radio_on(&adapter).await {
                Ok(on) => report(if on { State::Ready } else { State::Off }, &addr),
                Err(e) => { log(&format!("radio state check FAILED: {e}")); return Err(e) }
            },
            s = rx.recv() => {
                let Some(sock) = s else { return Err(Unavailable(State::Error, "listener closed".into()).into()) };
                let label = format!("bt {}", sock.Information().and_then(|i| i.RemoteAddress()).and_then(|h| h.DisplayName()).map(|n| n.to_string()).unwrap_or_default());
                log(&format!("accepted RFCOMM connection from {label}"));
                let (a, b) = duplex(64 * 1024);
                accept(Box::new(a), label);
                let log = log.clone();
                // WinRT async futures are not Send: give each connection its own small runtime thread.
                std::thread::spawn(move || {
                    let rt = tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap();
                    let r = rt.block_on(bridge(&sock, b));
                    log(&match r { Ok(()) => "connection closed".to_string(), Err(e) => format!("connection I/O error: {e}") });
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
