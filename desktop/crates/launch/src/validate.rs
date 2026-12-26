//! Input checks. Everything that reaches the OS goes through one of these.

fn clean(s: &str) -> bool {
    !s.is_empty() && s.len() <= 2048 && !s.chars().any(|c| c.is_control() || c.is_whitespace())
}

/// Host part of an `https://host[:port]/...` URL, lowercased; None if there is userinfo or it is not https.
fn https_host(u: &str) -> Option<String> {
    let rest = u.strip_prefix("https://")?;
    let auth = rest.split(['/', '?', '#']).next()?;
    if auth.is_empty() || auth.contains('@') || auth.contains('\\') { return None }
    Some(auth.to_ascii_lowercase())
}

/// URIs a launcher may open: discord:, spotify:, or http(s). Everything else (file:, ms-msdt:, javascript:...) is refused.
pub fn valid_uri(u: &str) -> bool {
    if !clean(u) { return false }
    let l = u.to_ascii_lowercase();
    l.starts_with("discord:") || l.starts_with("spotify:") || (l.starts_with("https://") || l.starts_with("http://")) && !l.contains('\\') && !l[l.find("//").unwrap() + 2..].split(['/', '?', '#']).next().unwrap_or("").contains('@')
}

/// A Spotify link we are willing to open: `spotify:<type>:<id>` or `https://open.spotify.com/...`. Nothing else.
pub fn spotify_url(u: &str) -> Result<String, String> {
    let u = u.trim();
    if !clean(u) { return Err("Not a valid link".into()) }
    if let Some(rest) = u.strip_prefix("spotify:") {
        let ok = !rest.is_empty() && rest.split(':').all(|p| !p.is_empty() && p.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-'));
        return if ok { Ok(u.into()) } else { Err("Not a valid spotify: link".into()) };
    }
    match https_host(u) {
        Some(h) if h == "open.spotify.com" => Ok(u.into()),
        _ => Err("Only open.spotify.com links or spotify: links are allowed".into()),
    }
}

/// Process names are compared, never executed: letters, digits and . _ - only.
pub fn valid_process(p: &str) -> bool {
    !p.is_empty() && p.len() <= 64 && p.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-'))
}

/// Program path chosen on the PC: absolute (Windows drive/UNC or Unix), no NUL or control characters.
pub fn valid_exe_path(p: &str) -> bool {
    if p.is_empty() || p.len() > 1024 || p.chars().any(|c| c.is_control()) { return false }
    let b = p.as_bytes();
    p.starts_with('/') || p.starts_with("\\\\") || (b.len() > 3 && b[0].is_ascii_alphabetic() && b[1] == b':' && (b[2] == b'\\' || b[2] == b'/'))
}

/// An enumerated app: an absolute path, or a bare desktop-file id.
pub fn valid_app(a: &str) -> bool {
    valid_exe_path(a) || (!a.is_empty() && a.len() <= 128 && a.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'-')))
}

/// A link entry added from the phone: https:// (no userinfo) or the Spotify forms. Returns (link, opens via the OS handler so the Spotify app takes it).
pub fn link_target(u: &str) -> Result<(String, bool), String> {
    let u = u.trim();
    if let Ok(s) = spotify_url(u) { return Ok((s, true)) }
    if clean(u) && https_host(u).is_some_and(|h| h.contains('.') && !h.contains(':')) { return Ok((u.into(), false)) }
    Err("Only https:// links and Spotify links can be added".into())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn spotify_links() {
        for ok in ["https://open.spotify.com/socialsession/abc123?si=x", "spotify:user:abc", "https://OPEN.spotify.com/jam/x"] { assert!(spotify_url(ok).is_ok(), "{ok}") }
        for bad in ["", "http://open.spotify.com/x", "https://evil.com/open.spotify.com", "https://open.spotify.com.evil.com/x", "https://open.spotify.com@evil.com/x", "https://open.spotify.com\\@evil.com/", "file:///C:/x.exe", "spotify:", "spotify:a b", "javascript:alert(1)", "https://open.spotify.com/x y", "https://open.spotify.com:8080/x", "calc.exe"] { assert!(spotify_url(bad).is_err(), "{bad}") }
    }
    #[test]
    fn uris() {
        for ok in ["discord://", "spotify:", "https://example.com/a?b=c", "http://localhost"] { assert!(valid_uri(ok), "{ok}") }
        for bad in ["file:///etc/passwd", "ms-msdt:/id", "javascript:1", "https://u@evil.com", "cmd /c calc", "", "discord:// x"] { assert!(!valid_uri(bad), "{bad}") }
    }
    #[test]
    fn links() {
        assert_eq!(link_target("https://open.spotify.com/socialsession/x").unwrap().1, true);
        assert_eq!(link_target("spotify:user:me").unwrap().1, true);
        assert_eq!(link_target(" https://example.com/a?b=1 ").unwrap(), ("https://example.com/a?b=1".into(), false));
        for bad in ["http://example.com", "file:///C:/a.exe", "javascript:alert(1)", "https://u@evil.com", "https://localhost", "https://a.com:99/x", "ftp://x.com", "calc", "https://a.com/x y", ""] { assert!(link_target(bad).is_err(), "{bad}") }
    }
    #[test]
    fn paths_and_processes() {
        assert!(valid_exe_path("C:\\Program Files\\Spotify\\Spotify.exe") && valid_exe_path("/usr/bin/spotify") && valid_exe_path("\\\\srv\\share\\a.exe"));
        assert!(!valid_exe_path("spotify.exe") && !valid_exe_path("..\\a.exe") && !valid_exe_path("C:\\a\0.exe") && !valid_exe_path(""));
        assert!(valid_process("Discord.exe") && !valid_process("a b") && !valid_process("a;b") && !valid_process(""));
    }
}
