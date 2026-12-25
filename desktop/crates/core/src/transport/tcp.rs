use super::*;
use tokio::net::TcpListener;

/// Dev-only listener (`--dev-tcp <port>`), loopback. Android emulator: 10.0.2.2:<port>;
/// real phone: `adb reverse tcp:<port> tcp:<port>`. Plain TCP, so never bind it beyond loopback.
pub struct TcpTransport(pub u16);

#[async_trait]
impl Transport for TcpTransport {
    fn name(&self) -> &'static str {
        "tcp-dev"
    }
    async fn serve(&self, accept: Accept, report: Report, _log: Log) -> anyhow::Result<()> {
        let l = TcpListener::bind(("127.0.0.1", self.0)).await?;
        report(State::Ready, &l.local_addr()?.to_string());
        loop {
            let (s, peer) = l.accept().await?;
            accept(Box::new(s), format!("tcp {peer}"));
        }
    }
}
