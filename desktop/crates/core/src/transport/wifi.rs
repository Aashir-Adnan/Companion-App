//! Wi-Fi (LAN) transport: TCP listeners bound to each private IPv4 interface address (never
//! 0.0.0.0, never a public address), plus a DNS-SD advert `_kon._tcp` named after the PC.
//! Listens only while a phone is paired (or a pairing QR is pending). Sessions over it must use
//! the v2 encrypted handshake (session::requires_secure).
use super::*;
use mdns_sd::{IfKind, ServiceDaemon, ServiceInfo};
use std::{net::{IpAddr, Ipv4Addr}, time::Duration};
use tokio::{net::TcpListener, task::JoinSet, time::sleep};

pub struct WifiTransport {
    /// DNS-SD instance name: the PC name, as in the pairing QR.
    pub instance: String,
    /// preferred port (protocol::LAN_PORT); a free one is used if it is taken
    pub port: u16,
    /// true while at least one pairing exists
    pub enabled: Arc<dyn Fn() -> bool + Send + Sync>,
}

/// Private (RFC 1918) and link-local IPv4 addresses: the "same network" scope.
/// shortcut: IPv4 only; add ULA IPv6 if an IPv6-only LAN ever shows up.
pub fn lan_scope(ip: Ipv4Addr) -> bool {
    (ip.is_private() || ip.is_link_local()) && !ip.is_loopback()
}

fn lan_ips() -> Vec<Ipv4Addr> {
    let mut v: Vec<Ipv4Addr> = if_addrs::get_if_addrs()
        .unwrap_or_default()
        .into_iter()
        .filter_map(|i| match i.ip() {
            IpAddr::V4(ip) if lan_scope(ip) => Some(ip),
            _ => None,
        })
        .collect();
    v.sort();
    v.dedup();
    v
}

/// DNS host label from the PC name ("Studio PC" -> "Studio-PC.local.").
pub fn host_label(name: &str) -> String {
    let h: String = name.chars().map(|c| if c.is_ascii_alphanumeric() { c } else { '-' }).collect();
    let h = h.trim_matches('-');
    format!("{}.local.", if h.is_empty() { "kon" } else { h })
}

#[async_trait]
impl Transport for WifiTransport {
    fn name(&self) -> &'static str {
        "wifi"
    }
    async fn serve(&self, accept: Accept, report: Report, log: Log) -> anyhow::Result<()> {
        loop {
            if !(self.enabled)() {
                report(State::Off, "not listening: no paired phone");
                sleep(Duration::from_secs(2)).await;
                continue;
            }
            let ips = lan_ips();
            if ips.is_empty() {
                report(State::NoAdapter, "not on a network");
                sleep(Duration::from_secs(3)).await;
                continue;
            }
            // Same port on every interface, so one advert (and one QR port) covers them all.
            let mut port = self.port;
            let mut listeners = vec![];
            for ip in &ips {
                let r = match TcpListener::bind((*ip, port)).await {
                    Err(e) if listeners.is_empty() && port != 0 => {
                        log(&format!("port {port} busy on {ip} ({e}), using a free port"));
                        port = 0;
                        TcpListener::bind((*ip, 0)).await
                    }
                    r => r,
                };
                match r {
                    Ok(l) => {
                        port = l.local_addr()?.port();
                        listeners.push(l);
                    }
                    Err(e) => log(&format!("listen on {ip}:{port} FAILED: {e}")),
                }
            }
            if listeners.is_empty() {
                return Err(anyhow::anyhow!("could not listen on any LAN address"));
            }
            let bound: Vec<Ipv4Addr> = listeners.iter().filter_map(|l| match l.local_addr().ok()?.ip() { IpAddr::V4(ip) => Some(ip), _ => None }).collect();
            let addrs = bound.iter().map(|ip| format!("{ip}:{port}")).collect::<Vec<_>>().join(", ");
            let mdns = advertise(&self.instance, &bound, port);
            let detail = match &mdns {
                Ok(_) => {
                    log(&format!("listening on {addrs}, advertised as \"{}\" ({})", self.instance, protocol::MDNS_SERVICE));
                    addrs
                }
                Err(e) => {
                    log(&format!("listening on {addrs}; mDNS advert FAILED: {e}"));
                    format!("{addrs} (not advertised: {e})")
                }
            };
            report(State::Ready, &detail);
            let mut tasks = JoinSet::new();
            for l in listeners {
                let (accept, log) = (accept.clone(), log.clone());
                tasks.spawn(async move {
                    loop {
                        match l.accept().await {
                            Ok((s, peer)) => {
                                let _ = s.set_nodelay(true);
                                accept(Box::new(s), format!("wifi {peer}"));
                            }
                            Err(e) => {
                                log(&format!("accept FAILED: {e}"));
                                sleep(Duration::from_millis(500)).await;
                            }
                        }
                    }
                });
            }
            // Re-plan when the pairing set empties or the PC's addresses change (DHCP, Wi-Fi switch).
            while (self.enabled)() && lan_ips() == ips {
                sleep(Duration::from_secs(3)).await;
            }
            tasks.abort_all();
            if let Ok((d, _)) = mdns {
                let _ = d.shutdown();
            }
            log("network or pairings changed, re-listening");
        }
    }
}

/// Register the DNS-SD service on exactly the interfaces we listen on. No secrets in the TXT record.
fn advertise(instance: &str, ips: &[Ipv4Addr], port: u16) -> anyhow::Result<(ServiceDaemon, String)> {
    let d = ServiceDaemon::new()?;
    d.disable_interface(IfKind::All)?;
    for ip in ips {
        d.enable_interface(IfKind::Addr(IpAddr::V4(*ip)))?;
    }
    let addrs: Vec<IpAddr> = ips.iter().map(|ip| IpAddr::V4(*ip)).collect();
    let info = ServiceInfo::new(protocol::MDNS_SERVICE, instance, &host_label(instance), &addrs[..], port, &[("v", "2")][..])?;
    let full = info.get_fullname().to_string();
    d.register(info)?;
    Ok((d, full))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lan_scope_is_private_and_link_local_only() {
        for ok in ["192.168.1.5", "10.0.0.2", "172.16.4.1", "169.254.3.3"] {
            assert!(lan_scope(ok.parse().unwrap()), "{ok}");
        }
        for no in ["127.0.0.1", "8.8.8.8", "100.64.0.1", "172.32.0.1", "0.0.0.0"] {
            assert!(!lan_scope(no.parse().unwrap()), "{no}");
        }
    }

    #[test]
    fn host_label_is_dns_safe() {
        assert_eq!(host_label("Studio PC"), "Studio-PC.local.");
        assert_eq!(host_label("Kön_box"), "K-n-box.local.");
        assert_eq!(host_label("!!"), "kon.local.");
    }
}
