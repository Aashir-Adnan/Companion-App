<p align="center">
  <img src="docs/readme/hero.svg" alt="Kön: Your phone, as a sound deck." width="100%">
</p>

<p align="center">
  <a href="https://github.com/Aashir-Adnan/Companion-App/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Aashir-Adnan/Companion-App?color=1DB7A6&label=release"></a>
  <a href="https://github.com/Aashir-Adnan/Companion-App/actions/workflows/android-release.yml"><img alt="android-release" src="https://github.com/Aashir-Adnan/Companion-App/actions/workflows/android-release.yml/badge.svg"></a>
  <a href="https://github.com/Aashir-Adnan/Companion-App/actions/workflows/desktop-release.yml"><img alt="desktop-release" src="https://github.com/Aashir-Adnan/Companion-App/actions/workflows/desktop-release.yml/badge.svg"></a>
  <br>
  <img alt="Android" src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Windows" src="https://img.shields.io/badge/Windows-supported-0078D4?logo=windows&logoColor=white">
  <img alt="macOS" src="https://img.shields.io/badge/macOS-supported-000000?logo=apple&logoColor=white">
  <img alt="Linux" src="https://img.shields.io/badge/Linux-AppImage-FCC624?logo=linux&logoColor=black">
</p>

**Kön** turns your phone into a physical-style pad deck for the [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) soundboard on your computer. Install the phone app and the desktop companion, scan one QR code to pair, and your boards and sounds show up as big pads on the phone. Tap a pad and it plays on the PC. Pairing is a one-time step; after that the phone reconnects over Bluetooth by itself.

> Kön is an independent companion project. It is **not affiliated with or endorsed by** Sound Deck Studio or its author.

## Get it

Always the newest build: **[Releases → latest](https://github.com/Aashir-Adnan/Companion-App/releases/latest)**. Pick the file for your device from the *Assets* list there.

| You have | Download from the latest release |
|---|---|
| Android phone (8 or newer) | the `.apk` file |
| Windows PC | the `.exe` (installer) or `.msi` |
| Mac | the `.dmg` |
| Linux PC | the `.AppImage` (no Sound Deck Studio on Linux, so mainly for development) |

On Android you may need to allow installing from your browser once (the system will ask).

## Pair in 3 steps

<p align="center">
  <img src="docs/readme/how-it-works.svg" alt="Scan the QR code, Bluetooth links up, press a pad, the sound plays on your PC." width="100%">
</p>

1. **Start Sound Deck Studio** and turn on *External control* in its settings, then open Kön on the PC.
2. **Scan the QR** shown by Kön on the PC with the Kön phone app (one time).
3. **Press a pad.** The phone connects over Bluetooth and the sound plays on the PC.

## Screenshots

<table align="center">
  <tr>
    <td align="center"><img src="docs/readme/phone-deck.png" alt="Phone: the pad deck" width="170"></td>
    <td align="center"><img src="docs/readme/phone-scan.png" alt="Phone: scanning the pairing QR" width="170"></td>
    <td align="center"><img src="docs/readme/phone-connected.png" alt="Phone: connected" width="170"></td>
    <td align="center"><img src="docs/readme/desktop-home.png" alt="Desktop: home, connected" width="170"></td>
    <td align="center"><img src="docs/readme/desktop-pair.png" alt="Desktop: waiting for a phone to scan" width="170"></td>
  </tr>
  <tr>
    <td align="center"><sub>Pad deck</sub></td>
    <td align="center"><sub>Scan to pair</sub></td>
    <td align="center"><sub>Connected</sub></td>
    <td align="center"><sub>Desktop home</sub></td>
    <td align="center"><sub>Desktop pairing</sub></td>
  </tr>
</table>

## Features

| | |
|---|---|
| <img src="docs/readme/icons/soundboard.svg" width="22" alt=""> | **Pad deck.** Your Sound Deck Studio boards as tabs, each sound as a coloured pad. |
| <img src="docs/readme/icons/stop-all.svg" width="22" alt=""> | **Stop all** and a **volume slider** always within thumb reach. |
| <img src="docs/readme/icons/pair.svg" width="22" alt=""> | **One-scan pairing.** A QR code, once. |
| <img src="docs/readme/icons/bluetooth.svg" width="22" alt=""> | **Bluetooth link** with automatic reconnect. |
| <img src="docs/readme/icons/lock.svg" width="22" alt=""> | **Private by design.** Every connection is authenticated with a shared secret that never crosses the wire. |
| <img src="docs/readme/icons/download.svg" width="22" alt=""> | **Self-updating.** Both apps tell you when a new release is out. |
| <img src="docs/readme/icons/usb.svg" width="22" alt=""> | **USB**: *coming soon*. Not built yet; Bluetooth is the only link today. |

## How it works

The desktop companion sits next to Sound Deck Studio and talks to it through its documented External control API on `127.0.0.1`. The phone talks to the companion over a small framed-JSON protocol on Bluetooth. Pad presses go phone → companion → Sound Deck Studio, and playback state comes back the same way. Details: [docs/protocol.md](docs/protocol.md).

## Updates

Both apps check this repository's GitHub Releases at start and every few hours. A newer version shows a dismissible "Update available" banner; it never blocks you. Android downloads the APK and hands it to the system installer (you confirm). The desktop app uses a signed updater.

## Requirements

- [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) on **Windows or macOS**, with External control enabled
- The Kön desktop app on the same PC
- An **Android 8+** phone with Bluetooth
- A PC with Bluetooth

## Troubleshooting

- **Pads don't appear / "Sound Deck Studio not running":** start it and make sure *External control* is on in its settings.
- **Phone won't connect:** check Bluetooth is on for both devices and the phone is paired with this PC in Kön. Use *Forget* on the desktop and pair again if needed.
- **Update fails to install on Android:** allow "install unknown apps" for the app that downloaded it, then retry.

## Development

```
android/   Kotlin + Jetpack Compose app        → android/README.md
desktop/   Tauri v2 + Rust companion           → desktop/README.md
docs/      wire protocol shared by both
design/    logo, icons, colour tokens, previews
```

- **Android:** JDK 17 + Android SDK, then `cd android && ./gradlew assembleDebug`. See [android/README.md](android/README.md).
- **Desktop:** Rust + Tauri v2 deps, then `cd desktop && cargo test --workspace`. See [desktop/README.md](desktop/README.md).
- **Mock mode** (no Sound Deck Studio needed, e.g. on Linux): `cd desktop && cargo run -p companion-core --bin companiond -- --mock --dev-tcp 41800`, then use *Developer connect* in the Android app.
- Releases: push a tag `v*`; the two release workflows build and publish the assets.

## Credits & third-party

- [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) is a separate project by its author, licensed GPLv3. Kön only talks to it through its public External control API and ships none of its code.
- The settings icon is [Feather](https://github.com/feathericons/feather) (MIT, © Cole Bemis); see [design/icons/THIRD_PARTY.md](design/icons/THIRD_PARTY.md). All other icons and the logo are drawn for Kön.
