# Phone <-> Desktop Kön wire protocol v2

Transports (byte streams): Wi-Fi/LAN TCP, Bluetooth Classic RFCOMM, USB (Android Open Accessory bulk pipe; not working yet). Same protocol on all. A loopback TCP listener (dev only) may carry it too.
v2 adds the encrypted channel (below). It is mandatory on every transport except Bluetooth, which still accepts the v1 handshake of v0.4.x apps.

## Framing
`u32 big-endian length` + UTF-8 JSON object. Max frame 1 MiB. Handshake frames (`challenge`, `auth`) are always plaintext; in v2 every later frame is sealed (see Encrypted channel).

## Envelope
`{"v":2,"module":"<name>"|"core","type":"<type>", ...}` (receivers ignore `v`; v0.4.x sends 1)
- `module:"core"`: connection/pairing/update messages (below).
- `module:"sounddeck"`: the payload is a Sound Deck Studio External control API v1 message passed through unchanged (see .claude/knowledge/desktop-api.md / the SoundDeck repo docs/control-api.md): phone sends `command`; companion forwards it over its own WS to 127.0.0.1:41730 (it owns the token, phone never sees it) and returns `result`/`event`/`welcome` as-is. Phone does not send `hello`; the companion answers `core.ready` then a `welcome`-equivalent snapshot. Images: `sound.image` works as in the API.
- `module:"media"`: what the PC is playing (Spotify or any app that uses the Windows media controls). Windows only: the companion reads SMTC (`GlobalSystemMediaTransportControlsSessionManager`, preferring a Spotify session) and sets the master volume via Core Audio. No Spotify account or Web API. `core.ready` carries `"media":{"status":"connected"|"unavailable"}` (unavailable = not Windows; the phone shows that instead of controls).
  - Phone -> PC: `{"type":"command","command":"media.toggle|media.play|media.pause|media.next|media.prev"}`, `{"type":"command","command":"media.volume","value":0..1}` (system volume, clamped).
  - PC -> phone: `{"type":"state","available":bool,"playing":bool,"title":str,"artist":str,"volume":0..1,"coverId":str|null}`, pushed when it changes (polled once a second and right after a command). `available:false` = no media session.
  - PC -> phone: `{"type":"cover","coverId":str,"mime":"image/jpeg","data":"<b64url>"}`: the cover downscaled to 160 px (JPEG q72, a few KB), sent once per new cover and before the `state` that names it. `coverId` = FNV-1a of the JPEG; the phone caches recent covers by id.
- Future modules use their own `module` name; the app must ignore unknown modules.

## Pairing (QR)
Kön shows QR with JSON: `{"v":1,"name":"<pc name>","bt":"<BT MAC>","secret":"<32 random bytes base64url>","lan":<Wi-Fi TCP port>}`. Phone stores it (Keystore). The secret never crosses the wire. The QR `v` stays 1 (v0.4.x phones refuse other values); `lan` is optional and new (older phones ignore it, older QRs lack it). `name` is also the PC's DNS-SD instance name.

## Wi-Fi discovery
The desktop listens only while a phone is paired (or a pairing QR is pending), on TCP port 41731 (a free port if taken), bound to each private/link-local IPv4 address of the PC (never 0.0.0.0 or a public address). It advertises DNS-SD `_kon._tcp.local.`, instance = PC name, TXT `v=2`; no secrets in the advert. The phone resolves the advert by name every time (IPs change; Android NsdManager + multicast lock), connects only to private/link-local addresses, and falls back to the last address that worked (routers that block multicast). An auth failure on that remembered address is treated as "PC not found" (the address now belongs to someone else), not as a bad pairing.

## Handshake (every connection)
1. Kön -> `{"v":2,"module":"core","type":"challenge","nonce":"<cn, b64url 16B>","secure":["aes256gcm"]}`
2. Phone (v2) -> `{"v":2,"module":"core","type":"auth","nonce":"<pn, b64url 16B>","secure":"aes256gcm","mac":"<b64url HMAC-SHA256(secret, "kon2-auth|aes256gcm|"+cn+"|"+pn)>"}`
3. Kön -> `ready`, **sealed** with the new channel: `{"v":2,"module":"core","type":"ready","ack":true,"modules":["sounddeck","media"],"companionVersion":..,"sounddeck":{"status":"connected|disabled|not-running"},"media":{"status":"connected|unavailable"}}`. No `mac`: a ready that decrypts proves the companion knows the secret and saw the fresh `pn`.

Legacy v1 (v0.4.x phones, **Bluetooth only**): the phone answers `{"type":"auth","nonce":pn,"mac":HMAC(secret, cn)}` (no `secure`), and Kön answers a plaintext `ready` carrying `"mac":HMAC(secret, pn)`; the session stays unencrypted. Kön refuses the v1 auth on Wi-Fi/TCP/USB. A v2 phone refuses a challenge without the `secure` offer on Wi-Fi/TCP; on Bluetooth it accepts it (to reach a v0.4.x desktop). The v2 mac covers the suite and both nonces, so a v2 auth cannot be turned into a v1 one; stripping the offer from the challenge can downgrade a Bluetooth link only (see .claude/knowledge/security.md).
Wrong auth => companion closes (no detail). Phone verifies ready; failure => close. `sounddeck.status:"disabled"` means External control is off in SoundDeck: phone shows "turn on External control in SoundDeck settings".
No application data flows before step 3. Kön allows at most 8 unfinished handshakes on network transports, 10 s each, and locks a source (IP, or BT MAC) out for 5 min after 5 failed handshakes in 60 s (a dropped link mid-handshake is not counted). Showing a new pairing QR clears all lockouts.

## Encrypted channel (v2)
- Keys: `HKDF-SHA256(ikm = pairing secret, salt = "kon2|"+cn+"|"+pn)`, expanded to 32 bytes with info `"kon2 phone->pc"` and `"kon2 pc->phone"`: one key per direction.
- Frame: `u32 BE length` (= ciphertext + 16-byte tag) + `AES-256-GCM(key, nonce, plaintext JSON, aad = the 4 length bytes)`, max 1 MiB + 16. Nonce = 4 zero bytes + u64 BE frame counter, starting at 0 per direction (the sealed `ready` is pc->phone frame 0).
- The receiver only accepts the next counter: a tampered, replayed, reordered or reflected frame fails to open and the connection closes.
- Interop vector (both test suites): secret = 32 x 0x01, cn = 22 x "A", pn = 22 x "B", phone->pc frame 1 of `{"a":1}` = `0000001741fb9991f0cc208524a995b05c77af9e45c52f2b8a7e5a`.
- Implementations: desktop `aes-gcm` + `hkdf` crates (protocol crate); Android JCA `AES/GCM/NoPadding` + RFC 5869 HKDF over JCA HmacSHA256 (proto/Crypto.kt). Keys are never logged.

## Commands across a transport switch
If `ready.ack` is true, the phone adds `"mid":"<epoch>-<n>"` to every module `command`. Kön strips it, answers `{"module":"core","type":"ack","mid":..}` on receipt, and runs each mid once per phone (last 512 remembered, across connections). The phone keeps unacked commands and replays them, in order, on the next link; commands with no link wait up to 10 s, then are dropped (not fired late). Without `ack` (v0.4.x desktop) no `mid` is sent.
Auto-reconnect / transport order: dev TCP if the pairing has one, USB when attached, then Wi-Fi, then Bluetooth. On Bluetooth the phone probes Wi-Fi every 8 s and hands over once Wi-Fi authenticates; when a link drops it tries the others at once and keeps the connected UI for up to 4 s (modules keep their state) before showing the checklist. A hand-over is a new connection to Kön, so held SoundDeck presses are released by it.

## Updates (non-blocking)
Both apps check GitHub Releases of this repo on start and every ~6h. A newer version shows a dismissible banner/pop-up ("Update available" / "Later"); never blocks use. Android downloads the release APK and hands it to the system installer (user confirms; Android forbids silent installs). Desktop uses the Tauri updater (signed manifest `latest.json` in the release). Version compat: `core.ready` also carries `"companionVersion"`; phone warns (not blocks) if protocol `v` differs.
