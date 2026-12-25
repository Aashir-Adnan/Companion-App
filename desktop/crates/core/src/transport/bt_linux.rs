use super::*;
use bluer::{rfcomm::{Profile, Role}, ErrorKind};
use futures_util::StreamExt;
use std::time::Duration;

/// Turn a BlueZ error into a state the user can act on.
fn classify(e: bluer::Error) -> anyhow::Error {
    let text = format!("{e} {e:?}").to_lowercase();
    let u = if matches!(e.kind, ErrorKind::NotFound) {
        Unavailable(State::NoAdapter, "No Bluetooth adapter found".into())
    } else if text.contains("serviceunknown") || text.contains("not provided by any") || text.contains("no such file") || text.contains("connection refused") {
        Unavailable(State::Error, "The Bluetooth service (bluetoothd) is not running".into())
    } else if matches!(e.kind, ErrorKind::NotPermitted | ErrorKind::NotAuthorized) || text.contains("accessdenied") || text.contains("permission") {
        Unavailable(State::Error, format!("Not allowed to use Bluetooth: {e}"))
    } else {
        Unavailable(State::Error, e.to_string())
    };
    u.into()
}

pub async fn serve(accept: Accept, report: Report, log: Log) -> anyhow::Result<()> {
    let session = bluer::Session::new().await.map_err(classify)?;
    let adapter = session.default_adapter().await.map_err(classify)?;
    // Registering works while the radio is off; we do not power it on behind the user's back.
    let mut h = session
        .register_profile(Profile {
            uuid: protocol::SERVICE_UUID.parse::<uuid::Uuid>()?.into(),
            name: Some("Kön".into()),
            role: Some(Role::Server),
            require_authentication: Some(false), // our HMAC handshake authenticates; avoids a second PIN prompt
            require_authorization: Some(false),
            auto_connect: Some(false),
            ..Default::default()
        })
        .await
        .map_err(classify)?;
    let addr = adapter.address().await.map_err(classify)?.to_string();
    log(&format!("BlueZ profile registered, adapter {addr}"));
    let mut tick = tokio::time::interval(Duration::from_secs(3));
    loop {
        tokio::select! {
            _ = tick.tick() => {
                // also notices a removed adapter / stopped bluetoothd (errors -> retry loop)
                let on = adapter.is_powered().await.map_err(classify)?;
                report(if on { State::Ready } else { State::Off }, &addr);
            }
            req = h.next() => {
                let Some(req) = req else {
                    return Err(Unavailable(State::Error, "The Bluetooth service dropped our registration".into()).into());
                };
                let label = format!("bt {}", req.device());
                log(&format!("incoming RFCOMM from {}", req.device()));
                match req.accept() {
                    Ok(s) => accept(Box::new(s), label),
                    Err(e) => tracing::warn!("bt accept failed: {e}"),
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn state(e: anyhow::Error) -> State {
        e.downcast_ref::<Unavailable>().unwrap().0
    }
    fn err(kind: ErrorKind) -> bluer::Error {
        bluer::Error { kind, message: String::new() }
    }
    #[test]
    fn errors_map_to_actionable_states() {
        assert_eq!(state(classify(err(ErrorKind::NotFound))), State::NoAdapter);
        let denied = classify(err(ErrorKind::NotPermitted));
        assert!(denied.to_string().contains("Not allowed"));
        let dead = classify(err(ErrorKind::Internal(bluer::InternalErrorKind::DBus("org.freedesktop.DBus.Error.ServiceUnknown".into()))));
        assert!(dead.to_string().contains("bluetoothd"));
    }
}
