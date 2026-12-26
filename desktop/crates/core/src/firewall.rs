//! Windows Defender Firewall status for Kon's Wi-Fi listener, and the one-click fix.
//! The installer adds an inbound allow rule named "Kon" for Kon.exe on the Private profile
//! (src-tauri/windows/hooks.nsh). This only reads rules scoped to our own exe; the fix adds the
//! same rule (and removes block rules for our exe that Windows creates when its "allow access?"
//! prompt is cancelled) after a UAC prompt. It never touches other programs' rules or profiles.
use serde::Serialize;

#[derive(Serialize, Clone, Copy, PartialEq, Eq, Debug)]
#[serde(rename_all = "kebab-case")]
pub enum Firewall {
    /// an enabled allow rule for Kon.exe covers the Private profile, and no block rule
    Ok,
    /// no allow rule (e.g. MSI install or a portable copy): Windows will block or prompt
    NoRule,
    /// an enabled block rule for Kon.exe exists (it wins over allow rules)
    Blocked,
    /// the PC's current network is set to Public: the Private-only rule does not apply there
    PublicNetwork,
    /// could not read the firewall (PowerShell failed)
    Unknown,
    /// not Windows
    NotApplicable,
}

/// PowerShell that prints `allow=N block=M public=K` for our exe (read-only, no admin needed).
pub fn status_script(exe: &str) -> String {
    let exe = exe.replace('\'', "''");
    format!(
        "$r = Get-NetFirewallApplicationFilter -Program '{exe}' -ErrorAction SilentlyContinue | Get-NetFirewallRule -ErrorAction SilentlyContinue | Where-Object {{ $_.Enabled -eq 'True' -and $_.Direction -eq 'Inbound' }}; \
         $a = @($r | Where-Object {{ $_.Action -eq 'Allow' -and ($_.Profile -eq 'Any' -or $_.Profile -match 'Private') }}).Count; \
         $b = @($r | Where-Object {{ $_.Action -eq 'Block' }}).Count; \
         $p = @(Get-NetConnectionProfile -ErrorAction SilentlyContinue | Where-Object {{ $_.NetworkCategory -eq 'Public' }}).Count; \
         \"allow=$a block=$b public=$p\""
    )
}

/// Parse `status_script` output. Block wins, then a missing allow rule, then a Public network.
pub fn parse_status(out: &str) -> Firewall {
    let num = |k: &str| out.split_whitespace().find_map(|w| w.strip_prefix(k)?.parse::<u32>().ok());
    match (num("allow="), num("block="), num("public=")) {
        (Some(_), Some(b), _) if b > 0 => Firewall::Blocked,
        (Some(0), Some(_), _) => Firewall::NoRule,
        (Some(_), Some(_), Some(p)) if p > 0 => Firewall::PublicNetwork,
        (Some(_), Some(_), Some(_)) => Firewall::Ok,
        _ => Firewall::Unknown,
    }
}

/// Elevated script for the fix: same rule the installer adds, minus block rules for our exe only.
pub fn fix_script(exe: &str) -> String {
    let q = exe.replace('\'', "''");
    format!(
        "Get-NetFirewallApplicationFilter -Program '{q}' -ErrorAction SilentlyContinue | Get-NetFirewallRule -ErrorAction SilentlyContinue | Where-Object {{ $_.Action -eq 'Block' }} | Remove-NetFirewallRule; \
         Remove-NetFirewallRule -DisplayName 'Kon' -ErrorAction SilentlyContinue; \
         New-NetFirewallRule -DisplayName 'Kon' -Description 'Kon phone link over Wi-Fi (LAN)' -Direction Inbound -Action Allow -Profile Private -Program '{q}' | Out-Null"
    )
}

/// `powershell -EncodedCommand` argument: base64 of UTF-16LE, so no quoting of paths is involved.
pub fn encode_ps(script: &str) -> String {
    use base64::Engine;
    let b: Vec<u8> = script.encode_utf16().flat_map(|u| u.to_le_bytes()).collect();
    base64::engine::general_purpose::STANDARD.encode(b)
}

#[cfg(windows)]
fn powershell(args: &[&str]) -> std::io::Result<std::process::Output> {
    use std::os::windows::process::CommandExt;
    std::process::Command::new("powershell").args(["-NoProfile", "-NonInteractive"]).args(args).creation_flags(0x0800_0000 /* CREATE_NO_WINDOW */).output()
}

/// Current status (blocking: spawns PowerShell, ~1 s; call from a blocking thread).
pub fn status() -> Firewall {
    #[cfg(windows)]
    {
        let Ok(exe) = std::env::current_exe() else { return Firewall::Unknown };
        match powershell(&["-EncodedCommand", &encode_ps(&status_script(&exe.to_string_lossy()))]) {
            Ok(o) if o.status.success() => parse_status(&String::from_utf8_lossy(&o.stdout)),
            _ => Firewall::Unknown,
        }
    }
    #[cfg(not(windows))]
    Firewall::NotApplicable
}

/// Add the allow rule after a UAC prompt (blocking until the elevated PowerShell exits).
/// Err if the user declined the prompt or PowerShell failed.
pub fn fix() -> anyhow::Result<Firewall> {
    #[cfg(windows)]
    {
        let exe = std::env::current_exe()?;
        let inner = encode_ps(&fix_script(&exe.to_string_lossy()));
        // The outer, unelevated PowerShell only launches the elevated one; the inner script is fixed text + our own exe path.
        let outer = format!("$p = Start-Process powershell -Verb RunAs -Wait -PassThru -WindowStyle Hidden -ArgumentList '-NoProfile','-NonInteractive','-EncodedCommand','{inner}'; exit $p.ExitCode");
        let o = powershell(&["-EncodedCommand", &encode_ps(&outer)])?;
        anyhow::ensure!(o.status.success(), "firewall change was cancelled or failed");
        Ok(status())
    }
    #[cfg(not(windows))]
    anyhow::bail!("only needed on Windows")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_status_orders_reasons() {
        assert_eq!(parse_status("allow=1 block=0 public=0\r\n"), Firewall::Ok);
        assert_eq!(parse_status("allow=1 block=1 public=0"), Firewall::Blocked);
        assert_eq!(parse_status("allow=0 block=0 public=1"), Firewall::NoRule);
        assert_eq!(parse_status("allow=2 block=0 public=1"), Firewall::PublicNetwork);
        assert_eq!(parse_status(""), Firewall::Unknown);
        assert_eq!(parse_status("Get-NetFirewallRule : error"), Firewall::Unknown);
    }

    #[test]
    fn scripts_quote_the_path_and_touch_only_our_exe() {
        let s = fix_script(r"C:\Program Files\O'Kon\Kon.exe");
        assert!(s.contains(r"-Program 'C:\Program Files\O''Kon\Kon.exe'"));
        assert!(s.contains("-Profile Private") && !s.contains("Public") && !s.contains("Set-NetConnectionProfile"));
        assert!(status_script("C:\\a'b.exe").contains("'C:\\a''b.exe'"));
        // UTF-16LE base64 of "a" is "YQA="
        assert_eq!(encode_ps("a"), "YQA=");
    }
}
