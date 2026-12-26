<p align="center">
  <img src="docs/readme/hero.svg" alt="Kön: Your phone, as a sound deck." width="100%">
</p>

<p align="center">
  <a href="https://github.com/Aashir-Adnan/Kon/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Aashir-Adnan/Kon?color=1DB7A6&label=release"></a>
  <a href="https://github.com/Aashir-Adnan/Kon/actions/workflows/android-release.yml"><img alt="android-release" src="https://github.com/Aashir-Adnan/Kon/actions/workflows/android-release.yml/badge.svg"></a>
  <a href="https://github.com/Aashir-Adnan/Kon/actions/workflows/desktop-release.yml"><img alt="desktop-release" src="https://github.com/Aashir-Adnan/Kon/actions/workflows/desktop-release.yml/badge.svg"></a>
  <br>
  <img alt="Android" src="https://img.shields.io/badge/Android-8%2B-3DDC84?logo=android&logoColor=white">
  <img alt="Windows" src="https://img.shields.io/badge/Windows-target-0078D4?logo=windows&logoColor=white">
  <img alt="Linux" src="https://img.shields.io/badge/Linux-AppImage-FCC624?logo=linux&logoColor=black">
</p>

**Kön** turns your phone into a desk companion for your Windows PC. Today that means a physical-style pad deck for the [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) soundboard, a now-playing page for whatever your PC is playing (Spotify included), and a settings "garage". Install the phone app and the desktop companion, scan one QR code to pair, and swipe between pages. After pairing, the phone reconnects over Bluetooth by itself.

> Kön is an independent companion project. It is **not affiliated with or endorsed by** Sound Deck Studio or its author.

## Get it

Always the newest build: **[Releases → latest](https://github.com/Aashir-Adnan/Kon/releases/latest)**. Pick the file for your device from the *Assets* list there.

| You have | Download from the latest release |
|---|---|
| Android phone (8 or newer) | the `.apk` file |
| Windows PC (the target) | `Kon_<version>_x64-setup.exe` (installer); an `.msi` is also attached |
| Linux PC | the `.AppImage` (no Sound Deck Studio or Windows media controls on Linux, so mainly for development) |

There is no Mac build. On Android you may need to allow installing from your browser once (the system will ask).

**Windows install notes:** the installer puts Kön in *Program Files* by default (you can pick another folder on the install page), so it may ask for admin approval, also when it updates. If you installed an earlier version for your user only, uninstall it first so you don't end up with two copies. The program is `Kon.exe`.

## Pair in 3 steps

<p align="center">
  <img src="docs/readme/how-it-works.svg" alt="Scan the QR code, Bluetooth links up, press a pad, the sound plays on your PC." width="100%">
</p>

1. **Start Sound Deck Studio** and turn on *External control* in its settings, then open Kön on the PC. A first-run guide walks you through it.
2. **Scan the QR** shown by Kön on the PC with the Kön phone app (one time).
3. **Press a pad.** The phone connects over Bluetooth and the sound plays on the PC.

## Screenshots

Phone (real device): the soundboard, now playing, the garage settings page, and the live connection checklist.

<p align="center">
  <img src="docs/readme/phone-deck.png" alt="Phone: soundboard page with pads" width="150">
  <img src="docs/readme/phone-media.png" alt="Phone: now playing page" width="150">
  <img src="docs/readme/phone-garage.png" alt="Phone: garage settings page" width="150">
  <img src="docs/readme/phone-checklist.png" alt="Phone: connection checklist" width="150">
</p>

Desktop: first-run guide, pairing with the connection checklist, and waiting for the phone.

<p align="center">
  <img src="docs/readme/desktop-guide.png" alt="Desktop: first-run guide" width="190">
  <img src="docs/readme/desktop-pair.png" alt="Desktop: pairing QR with checklist" width="190">
  <img src="docs/readme/desktop-home.png" alt="Desktop: connection checklist, waiting for a phone" width="190">
</p>

<sub>The phone's soundboard, now-playing and garage shots are from a real device on an early build of the scenery pages, so small details may differ in the current release.</sub>

## What works today

Swipe between pages on the phone:

| | |
|---|---|
| <img src="docs/readme/icons/soundboard.svg" width="22" alt=""> | **Soundboard.** Your Sound Deck Studio boards as tabs, each sound a pad. |
| <img src="docs/readme/icons/volume.svg" width="22" alt=""> | **Now playing.** Song, cover, previous / play / next and PC volume, read through Windows media controls (so it follows Spotify or anything else that reports there). The backlight follows the cover colour. Volume here is the PC volume. |
| <img src="docs/readme/icons/lock.svg" width="22" alt=""> | **Garage.** Connection info, pairing, guide and forgetting a phone. |
| <img src="docs/readme/icons/pair.svg" width="22" alt=""> | **One-scan pairing.** A single QR code, once; every connection is authenticated with a shared secret that never crosses the wire. |
| <img src="docs/readme/icons/bluetooth.svg" width="22" alt=""> | **Bluetooth link** with automatic reconnect and a live connection checklist (tap a step to see what it means). |
| <img src="docs/readme/icons/download.svg" width="22" alt=""> | **Auto-updates** on both apps, as a non-blocking pop-up. |

## In development

Not released yet. These live on unreleased branches, with no dates promised:

- Landscape-only phone app, with a page board in the garage to enable or disable each page
- Always-on clock page
- Claude Code monitor: see what Claude Code is doing on the PC, with notifications
- Fast launcher: Discord, your browser of choice and Spotify in one tap, and opening a Spotify Jam invite link
- Instant clip button using OBS's replay buffer
- League of Legends match-found alerts, with Accept from the phone
- A uniform "layered parallax scenery" art style across pages

**Limits, stated plainly**
- Windows is the target. USB is **not working yet** (Bluetooth is the only link).
- Spotify Jams can only be *joined* through an invite link: Spotify offers no way to create, name, start or stop a Jam from outside.
- Valorant match alerts are not supported. League's Accept will only ever happen when you tap it, never automatically.

## How it works

The desktop companion sits next to Sound Deck Studio and talks to it through its documented External control API on `127.0.0.1`. The phone talks to the companion over a small framed-JSON protocol on Bluetooth. Pad presses go phone → companion → Sound Deck Studio, and playback state comes back the same way. The now-playing page uses a separate `media` module on the PC, which reads and controls Windows media sessions and the system volume. Details: [docs/protocol.md](docs/protocol.md).

## Updates

Both apps check this repository's GitHub Releases at start and every few hours. A newer version shows a dismissible "Update available" banner; it never blocks you. Android downloads the APK and hands it to the system installer (you confirm). The desktop app uses a signed updater.

## Requirements

- [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) on **Windows**, with External control enabled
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

- **Clone:** `git clone https://github.com/Aashir-Adnan/Kon.git`
- **Android:** JDK 17 + Android SDK, then `cd android && ./gradlew assembleDebug`. See [android/README.md](android/README.md).
- **Desktop:** Rust + Tauri v2 deps, then `cd desktop && cargo test --workspace`. See [desktop/README.md](desktop/README.md).
- **Mock mode** (no Sound Deck Studio needed, e.g. on Linux): `cd desktop && cargo run -p companion-core --bin companiond -- --mock --dev-tcp 41800`, then use *Developer connect* in the Android app.
- Releases: push a tag `v*`; the two release workflows build and publish the assets.

## Credits & third-party

- [Sound Deck Studio](https://github.com/MaksimPeterburgskiy/sounddeck-studio) is a separate project by its author, licensed GPLv3. Kön only talks to it through its public External control API and ships none of its code.
- The settings icon is [Feather](https://github.com/feathericons/feather) (MIT, © Cole Bemis); see [design/icons/THIRD_PARTY.md](design/icons/THIRD_PARTY.md). All other icons and the logo are drawn for Kön.
