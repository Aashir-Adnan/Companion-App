# Phone <-> Desktop Kön wire protocol v1

Transports (byte streams): USB (Android Open Accessory bulk pipe) and Bluetooth Classic RFCOMM. Same protocol on both. A mock TCP listener (dev only) may carry it too.

## Framing
`u32 big-endian length` + UTF-8 JSON object. Max frame 1 MiB.

## Envelope
`{"v":1,"module":"<name>"|"core","type":"<type>", ...}`
- `module:"core"`: connection/pairing/update messages (below).
- `module:"sounddeck"`: the payload is a Sound Deck Studio External control API v1 message passed through unchanged (see .claude/knowledge/desktop-api.md / the SoundDeck repo docs/control-api.md): phone sends `command`; companion forwards it over its own WS to 127.0.0.1:41730 (it owns the token, phone never sees it) and returns `result`/`event`/`welcome` as-is. Phone does not send `hello`; the companion answers `core.ready` then a `welcome`-equivalent snapshot. Images: `sound.image` works as in the API.
- `module:"media"`: what the PC is playing (Spotify or any app that uses the Windows media controls). Windows only: the companion reads SMTC (`GlobalSystemMediaTransportControlsSessionManager`, preferring a Spotify session) and sets the master volume via Core Audio. No Spotify account or Web API. `core.ready` carries `"media":{"status":"connected"|"unavailable"}` (unavailable = not Windows; the phone shows that instead of controls).
  - Phone -> PC: `{"type":"command","command":"media.toggle|media.play|media.pause|media.next|media.prev"}`, `{"type":"command","command":"media.volume","value":0..1}` (system volume, clamped).
  - PC -> phone: `{"type":"state","available":bool,"playing":bool,"title":str,"artist":str,"volume":0..1,"coverId":str|null}`, pushed when it changes (polled once a second and right after a command). `available:false` = no media session.
  - PC -> phone: `{"type":"cover","coverId":str,"mime":"image/jpeg","data":"<b64url>"}`: the cover downscaled to 160 px (JPEG q72, a few KB), sent once per new cover and before the `state` that names it. `coverId` = FNV-1a of the JPEG; the phone caches recent covers by id.
- `module:"claude"`: what Claude Code is doing on the PC (read-only for the phone). Claude Code's hooks POST events to a loopback-only receiver in the companion (`127.0.0.1`, bearer token kept in the companion's data dir, browsers refused); the companion folds them into one state per session. `core.ready` carries `"claude":{"status":"listening"|"unavailable"}`. Only folder name, state, tool name and age are sent, never prompts, file contents or transcript paths.
  - PC -> phone: `{"type":"state","sessions":[{"id":str,"name":str,"state":"idle|working|waiting|finished|error","tool":str|null,"ageMs":n}]}`: the full list, pushed on connect and on every change. `name` = project folder, `tool` = current tool (working/waiting only), `ageMs` = time in this state (an age, so clocks need not agree). Empty `sessions` = no Claude Code running. `waiting` = permission prompt or question; `finished` = the turn ended and Claude waits for the next prompt; `error` = the turn ended on an API error.
  - Phone -> PC: nothing. The phone raises a notification when a session newly enters `finished`, `waiting` or `error` (not for the first snapshot after connecting).
- Future modules use their own `module` name; the app must ignore unknown modules.

## Pairing (QR)
Kön shows QR with JSON: `{"v":1,"name":"<pc name>","bt":"<BT MAC>","secret":"<32 random bytes base64url>"}`. Phone stores it (Keystore). The secret never crosses the wire.

## Handshake (every connection)
1. Kön -> `{"module":"core","type":"challenge","nonce":"<b64url 16B>"}`
2. Phone -> `{"module":"core","type":"auth","nonce":"<phone nonce>","mac":"<b64url HMAC-SHA256(secret, companionNonce)>"}`
3. Kön -> `{"module":"core","type":"ready","mac":"<HMAC-SHA256(secret, phoneNonce)>","modules":["sounddeck","media","claude"],"sounddeck":{"status":"connected|disabled|not-running"},"media":{"status":"connected|unavailable"}}`
Phone verifies the mac; mismatch => close. Wrong auth => companion closes (no detail). `sounddeck.status:"disabled"` means External control is off in SoundDeck: phone shows "turn on External control in SoundDeck settings".
Auto-reconnect: phone retries known transports; USB preferred when attached, else Bluetooth.

## Updates (non-blocking)
Both apps check GitHub Releases of this repo on start and every ~6h. A newer version shows a dismissible banner/pop-up ("Update available" / "Later"); never blocks use. Android downloads the release APK and hands it to the system installer (user confirms; Android forbids silent installs). Desktop uses the Tauri updater (signed manifest `latest.json` in the release). Version compat: `core.ready` also carries `"companionVersion"`; phone warns (not blocks) if protocol `v` differs.
