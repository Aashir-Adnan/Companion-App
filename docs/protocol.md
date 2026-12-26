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
- `module:"launch"`: one tap starts apps on the PC. **The phone only ever sends an id.** Launchers (name, icon, program/URI/browser, optional page) and presets (ordered launcher ids) are defined and stored on the PC (`launch.json`, edited in the desktop UI). Unknown ids are rejected, the same id is debounced (2.5 s), and every run is logged on the PC. Windows is the target; Linux works via xdg-open for testing; elsewhere opens fail per item.
  - PC -> phone: `{"type":"catalog","presets":[{"id","name","icon","items":[launcherId...]}],"launchers":[{"id","name","icon"}]}` on attach and whenever the PC settings change. No paths or URLs are ever sent. `icon` is a key (`discord|spotify|browser|jam|rocket|app|link`); unknown keys draw as `app`.
  - Phone -> PC: `{"type":"command","command":"launch.run","id":"<presetId|launcherId>","req":"<opaque>"}`. Extra fields are ignored.
  - PC -> phone, per item: `{"type":"progress","req","id":<what was asked>,"item":<launcherId>,"state":"launching|launched|already-running|failed","error":str|null}`; then `{"type":"result","req","id","ok":bool,"code":null|"unknown-id"|"too-fast"|"failed"}`.
  - **Gateways (carousel):** `catalog.launchers` is the ordered carousel (max 24), owned by the PC. The phone may edit it, but only from what the PC offers or a validated link, and every change is re-validated on the PC and persisted:
    - `{"type":"command","command":"launch.offers","req"}` -> `{"type":"offers","req","items":[{"id","name","icon"}]}`: what can be added (installed apps from Start Menu shortcuts, installed browsers, Discord/Spotify), minus entries already present. Ids only: no paths.
    - `launch.add` `{"offer":"<offer id>","req"}`: adds that offer. The target comes from the PC's own enumeration; unknown ids are rejected.
    - `launch.addlink` `{"url","name"?,"req"}`: a web link entry. Only `https://` (no userinfo, no port) or Spotify forms (`https://open.spotify.com/...`, `spotify:...`) pass. Spotify forms open through the OS handler so the Spotify app takes them (this is how a Jam invite joins); other links open in the browser chosen on the PC (else the system default).
    - `launch.remove` `{"id","req"}` removes an entry from the PC list (defaults included; they reappear in the offers). `launch.move` `{"id","dir":-1|1,"req"}` moves it one step.
    - Reply to add/addlink/remove/move: `{"type":"result","req","op":"add|addlink|remove|move","ok":bool,"code":null|"rejected","error":str|null}`, followed by a fresh `catalog`.
  - Spotify Jam: Spotify has no public API to create, name, start or stop a Jam, so we do not. The user pastes a Jam invite link once on the PC; it is validated (`https://open.spotify.com/...` or `spotify:` only) and opened as the launcher id `jam` (listed only while a link is set), which makes the Spotify app join that Jam. Links expire when the host ends the Jam.
- `module:"match"`: League of Legends queue/match state, (the PC watches the League client's local API; the phone can only answer a pending ready check, by an explicit tap; it cannot queue or change anything else). `core.ready` carries `"match":{"status":"connected"|"not-running"}` (`not-running` = League client closed; a normal state, shown as such).
  - PC -> phone: `{"type":"state","running":bool,"phase":str,"ready":{"state":str,"timer":secs,"response":"None"|"Accepted"|"Declined"}|null}`, sent on connect and on every change. `phase` is the League gameflow phase: `None`, `Lobby`, `Matchmaking` (in queue), `ReadyCheck` (match found; accept on the PC), `ChampSelect`, `GameStart`, `InProgress`, `WaitingForStats`, `PreEndOfGame`, `EndOfGame`, `Reconnect`; unknown names pass through. `ready` is set only during `ReadyCheck`; `timer` counts down.
  - Phone -> PC: `{"type":"command","command":"match.accept"|"match.decline"}`, sent only when the user taps the button on the phone (never automatic; there is no auto-accept). The PC forwards it to the League client only while the ready check is pending (phase `ReadyCheck`, `ready.state` `InProgress`, `ready.response` `None`) and replies `{"type":"result","command":...,"ok":bool,"code":"not-pending"|"not-running"|"failed"}` (`code` only when `ok:false`). Anything else from the phone is ignored.
- Future modules use their own `module` name; the app must ignore unknown modules.

## Pairing (QR)
Kön shows QR with JSON: `{"v":1,"name":"<pc name>","bt":"<BT MAC>","secret":"<32 random bytes base64url>"}`. Phone stores it (Keystore). The secret never crosses the wire.

## Handshake (every connection)
1. Kön -> `{"module":"core","type":"challenge","nonce":"<b64url 16B>"}`
2. Phone -> `{"module":"core","type":"auth","nonce":"<phone nonce>","mac":"<b64url HMAC-SHA256(secret, companionNonce)>"}`
3. Kön -> `{"module":"core","type":"ready","mac":"<HMAC-SHA256(secret, phoneNonce)>","modules":["sounddeck","media","claude","launch"],"sounddeck":{"status":"connected|disabled|not-running"},"media":{"status":"connected|unavailable"}}`
Phone verifies the mac; mismatch => close. Wrong auth => companion closes (no detail). `sounddeck.status:"disabled"` means External control is off in SoundDeck: phone shows "turn on External control in SoundDeck settings".
Auto-reconnect: phone retries known transports; USB preferred when attached, else Bluetooth.

## Updates (non-blocking)
Both apps check GitHub Releases of this repo on start and every ~6h. A newer version shows a dismissible banner/pop-up ("Update available" / "Later"); never blocks use. Android downloads the release APK and hands it to the system installer (user confirms; Android forbids silent installs). Desktop uses the Tauri updater (signed manifest `latest.json` in the release). Version compat: `core.ready` also carries `"companionVersion"`; phone warns (not blocks) if protocol `v` differs.
