# Companion desktop

Tauri v2 app (tray + small window) with a Rust core. It bridges the phone (Bluetooth RFCOMM, USB, or dev TCP) to Sound Deck Studio's External control API on `127.0.0.1`. Wire protocol: `docs/protocol.md`.

```
crates/protocol    framing + core handshake (HMAC), unit-tested
crates/pairing     paired-phone store (secrets in pairings.json, 0600)
crates/sounddeck   discovery file, upstream WS client, mock SoundDeck server
crates/core        module registry, sessions, transports (tcp-dev, bluetooth, usb stub), companiond bin
src-tauri/ + ui/   the Tauri app (static HTML/JS, no frontend build step)
```

## Dev setup (Linux)
Needs Rust and the Tauri v2 Linux deps (webkit2gtk-4.1, gtk3, libayatana-appindicator, libdbus-1, librsvg). Then:

```bash
cd desktop && cargo test --workspace
```

### Run with the mock SoundDeck so the Android app can connect
SoundDeck itself only exists for Windows/macOS. `--mock` starts a fake External control API in-process (2 boards, 12 sounds; play/press/release/stop, board.activate, volumes, settings, playback.changed events).

```bash
cd desktop && cargo run -p companion-core --bin companiond -- --mock --dev-tcp 41800
```

(or the GUI: `cargo run -p companion-desktop -- --mock --dev-tcp 41800`.) It prints a `DEV PAIRING: {...}` JSON line: the same JSON the QR carries, with a fixed dev secret (`bt` is filled in only when a Bluetooth adapter is up). The listener is plain TCP on `127.0.0.1:41800`:

- Android emulator: `10.0.2.2:41800`
- Real phone over USB: `adb reverse tcp:41800 tcp:41800`, then `127.0.0.1:41800` on the phone.

Pairings are stored in `~/.local/share/companion-app` (companiond; `--data-dir` overrides) or the Tauri app-data dir.

Against a real SoundDeck: omit `--mock`. It reads `<userData>/external-control.json` (`SOUNDDECK_USER_DATA` overrides the folder).

## Updates
`src-tauri/src/main.rs`: `REPO = "Aashir-Adnan/Companion-App"` (the one place to edit) builds the `latest.json` URL under GitHub Releases. The signing **public** key goes in `src-tauri/tauri.conf.json` under `plugins.updater.pubkey` (a placeholder now, so installs fail until it is set). Generate the pair with `npx tauri signer generate -w key.txt`; put the private key and password in the repo secrets `TAURI_SIGNING_PRIVATE_KEY` / `TAURI_SIGNING_PRIVATE_KEY_PASSWORD`. The app checks at start and every 6 h and shows a dismissible banner; it never blocks.

## Release
Push a tag `v*` (match the version in `tauri.conf.json` and Cargo): `.github/workflows/desktop-release.yml` builds Windows (NSIS+MSI), macOS (dmg, universal) and Linux (AppImage) bundles and publishes `latest.json`.

## Build the app
`npm install && npx tauri build` in `desktop/` (plain `cargo build` builds the binary only).

## Status
Bluetooth RFCOMM: implemented for Linux (BlueZ via `bluer`, not tested against a real phone). Windows/macOS: stub that reports "unavailable" (TODOs in `crates/core/src/transport/bluetooth.rs`). USB AOA: interface + stub only.
