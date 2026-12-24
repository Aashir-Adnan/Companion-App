# Phone <-> Desktop Companion wire protocol v1

Transports (byte streams): USB (Android Open Accessory bulk pipe) and Bluetooth Classic RFCOMM. Same protocol on both. A mock TCP listener (dev only) may carry it too.

## Framing
`u32 big-endian length` + UTF-8 JSON object. Max frame 1 MiB.

## Envelope
`{"v":1,"module":"<name>"|"core","type":"<type>", ...}`
- `module:"core"`: connection/pairing/update messages (below).
- `module:"sounddeck"`: the payload is a Sound Deck Studio External control API v1 message passed through unchanged (see .claude/knowledge/desktop-api.md / the SoundDeck repo docs/control-api.md): phone sends `command`; companion forwards it over its own WS to 127.0.0.1:41730 (it owns the token, phone never sees it) and returns `result`/`event`/`welcome` as-is. Phone does not send `hello`; the companion answers `core.ready` then a `welcome`-equivalent snapshot. Images: `sound.image` works as in the API.
- Future modules use their own `module` name; the app must ignore unknown modules.

## Pairing (QR)
Companion shows QR with JSON: `{"v":1,"name":"<pc name>","bt":"<BT MAC>","secret":"<32 random bytes base64url>"}`. Phone stores it (Keystore). The secret never crosses the wire.

## Handshake (every connection)
1. Companion -> `{"module":"core","type":"challenge","nonce":"<b64url 16B>"}`
2. Phone -> `{"module":"core","type":"auth","nonce":"<phone nonce>","mac":"<b64url HMAC-SHA256(secret, companionNonce)>"}`
3. Companion -> `{"module":"core","type":"ready","mac":"<HMAC-SHA256(secret, phoneNonce)>","modules":["sounddeck"],"sounddeck":{"status":"connected|disabled|not-running"}}`
Phone verifies the mac; mismatch => close. Wrong auth => companion closes (no detail). `sounddeck.status:"disabled"` means External control is off in SoundDeck: phone shows "turn on External control in SoundDeck settings".
Auto-reconnect: phone retries known transports; USB preferred when attached, else Bluetooth.

## Updates (non-blocking)
Both apps check GitHub Releases of this repo on start and every ~6h. A newer version shows a dismissible banner/pop-up ("Update available" / "Later"); never blocks use. Android downloads the release APK and hands it to the system installer (user confirms; Android forbids silent installs). Desktop uses the Tauri updater (signed manifest `latest.json` in the release). Version compat: `core.ready` also carries `"companionVersion"`; phone warns (not blocks) if protocol `v` differs.
