# Companion (Android)

Kotlin + Jetpack Compose, minSdk 26. First module: SoundDeck. Wire protocol: `../docs/protocol.md`.

## Build
Needs JDK 17 and the Android SDK (`local.properties` with `sdk.dir=...` or `ANDROID_HOME`).

```
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```

Release: push a tag `v1.2.3`; `.github/workflows/android-release.yml` builds a signed APK and attaches it to the Release.
Secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.
Set the real repo in `app/build.gradle.kts` (`GITHUB_REPO`, placeholder `Aashir-Adnan/Companion-App`) for update checks.

## Connect to the mock (TCP dev transport)
1. Start the mock/desktop companion listening on TCP (see `../desktop/`); note host:port and the pairing secret (base64url).
2. Emulator: host is `10.0.2.2`. Real phone: the PC's LAN IP (or `adb reverse tcp:PORT tcp:PORT` and use `127.0.0.1`).
3. In the app's Pair screen tap **Developer connect**, enter `host:port` and the secret, **Connect**.
   Alternatively a pairing QR may carry an extra `"tcp":"host:port"` field; the app tries it first.

## Untested without hardware
QR scan, Bluetooth RFCOMM and USB AOA need a real device/PC; only protocol, handshake, framing, update logic are unit-tested.
