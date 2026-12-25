# Kön UI critique (2026-12-25)

What I reviewed: the actual running UIs, not the mockups.
- **Desktop:** the real Tauri window (`companion-desktop --mock --dev-tcp 41800` on Linux/Wayland, `critique/desktop/before/real-window-home.png`). For every other state I used the real `desktop/ui` through the stubbed-Tauri harness (`design/previews/desktop-live.html`) at 420×640 and 2× DPR.
- **Android:** every designed state on a Pixel 8 emulator (API 35, 1080×2400). The debug `DemoActivity` now takes `--es s <PvName>` and renders any `Pv*` preview on the real device.

Screenshots are in `critique/{android,desktop}/{before,after}/<state>.png`. Each item below names the file to look at.

Legend: **P0** broken or confusing · **P1** clearly improvable · **P2** polish. ✅ fixed in this pass · 🟡 needs an owner decision (see the end) · ⏸ left as is.

## P0 — broken / confusing
1. ✅ **Desktop: the warning badge on the pair button was clipped.** When Bluetooth isn't ready, the main pair button gets a ⚠ badge. `.ibtn{overflow:hidden}` cut it down to a sliver, so the one cue that pairing won't work was invisible. Shots: `desktop/before/home-bt-off-update.png` → `after/home-bt-off-update.png`, `after/home-empty.png`.
2. ✅ **Android: "Pairing rejected" was a dead end.** When the desktop has forgotten the phone (AuthFailed), the phone showed "Can't reach PC" with Retry only. Retry fails forever, and re-pairing was hidden behind Settings → Pair. It now says "*PC* forgot this phone" and offers a primary Pair-again button. Shots: `android/before/PvUnreachable.png` → `android/after/PvRejected.png`.
3. ✅ **Android: Update added 2.4 s of fake latency.** Tapping Update ran a fake progress bar for 2.4 s and only then started the download. That breaks motion rule 4 (no latency on real actions), and the progress shown was invented. The download now starts on tap. The dialog shows an honest indeterminate sweep (translationX) until the system installer takes over. Shot: `android/after/PvUpdateDialog.png`.

## P1 — clearly improvable
4. ✅ **Settings and soundboard icons were near-identical.** Both were vertical sliders. The SoundDeck-off guide showed `soundboard → settings → switch`, and the two first nodes looked the same. Settings is now a gear (Feather "settings", MIT), on both apps. Shots: `desktop/before/home-sd-off.png` → `after/home-sd-off.png`, plus `android/after/*` (gear top-right).
5. ✅ **The USB icon was busy.** It was a trident with a circle, a square and an arrowhead, unreadable at 20 px. It is now a simple plug. Shots: `android/before/PvConnecting.png` → `after/PvConnecting.png`, desktop home USB tile.
6. ✅ **Android tap targets under 48 dp.** Gear, back, close, skip, mute and update-banner buttons were 44 dp. Hold-to-forget was 44, the volume track 44, the switch 28 dp tall, and board chips about 38 dp tall. `IconBtn` now has a 48 dp floor. The switch, hold button and volume track use 48 dp touch boxes. Board chips keep a 40 dp look inside a 48 dp touch box. Shots: `android/after/PvDeck.png`, `PvSettings.png`.
7. ✅ **Desktop home Bluetooth tile showed the adapter MAC** (`A4:C3:F0:12:9E:7B`), or "Bluetooth is off" in 12 px dim text. The MAC means nothing to the user, and the state text duplicated the icon, its tint, the slash and the dot. The tile is now icon-only and centered, with an aria-label. The details stay on the Bluetooth screen. Shots: `desktop/before/home-connected.png` → `after/home-connected.png`.
8. ✅ **Android Settings clutter.** A lone 20 px desktop icon worked as a "section header", and a refresh icon next to the version looked like a check-for-updates button but did nothing. Both are removed; the version reads `v0.1.0`. Shots: `android/before/PvSettings.png` → `after/PvSettings.png`.
9. ✅ **Desktop phone rows: redundant "connected" sub-label.** The green dot already says it. Only "2 h ago" remains, for offline phones. Long phone names now get an ellipsis instead of wrapping. Shot: `desktop/after/home-connected.png`.
10. ✅ **Desktop motion rule 1 (transform/opacity only).** The real toggle transitioned `background`, and `.ibtn` transitioned `color`. The toggle track now crossfades by opacity and the knob moves by transform. Color transitions are removed. Shot: `desktop/after/settings.png`.
11. ✅ **Desktop motion rule 2 (tokens).** The FLIP reorder hard-coded `240ms` and a cubic-bezier, and hold-to-forget hard-coded `600`. Both now read `--dur-med`, `--ease-out` and `--dur-hold` from `tokens.css`, so reduced motion (dur → 0) also zeroes the FLIP.
12. ✅ **Desktop keyboard focus was invisible** (only the toggle had a focus ring). All buttons now get a 2 px accent-bright `:focus-visible` ring. This matters on Windows, where Tab works in WebView2.
13. ✅ **Desktop: hold-to-forget target was 32 px.** It is now 40 px. The text is a mouse target, but it is the one destructive control.
14. 🟡 **Windows DPI: a 420×640 window can be taller than the screen.** The window size is logical, and `resizable:false` is set. A 1366×768 laptop at 125 % has about 614 logical px of height minus the taskbar, so the pair button and dock fall off-screen. 1080p at 150 % (≈680 px usable) is fine. Options are in the owner list.
15. ⏸ **Android: the connected flash blocks the deck for 900 ms** on every (re)connect (`MainActivity`, `delay(900)`). It is the single hero effect, but it delays a real action. Listed for the owner.

## P2 — polish
16. ⏸ Deck: with 9 sounds, the pads fill the top 40 % and the middle is dead space (`android/after/PvDeck.png`). An adaptive grid that grows pads to fill the height would feel more like a physical deck. This is a layout taste call.
17. ⏸ Deck header: the 32 dp logo reads as "K8", and the green connection dot is tiny. A K + one dot small mark (like desktop `kon-mark-small.svg`) would read better. Android has no small mark drawable yet.
18. ⏸ The Stop-all icon (ring + square) reads as "record/stop", not "stop *all*". It turns red only while something plays, which helps.
19. ⏸ Desktop "soon" pill on the USB tile is 11 px dim on raised: 4.25:1, under AA 4.5. It sits on a disabled tile (`opacity:.55`), which WCAG exempts, but it is still text that could go.
20. ⏸ Desktop Settings: the refresh icon before the version is decorative, next to a real check button (`desktop/after/settings.png`). Same issue as #8 on Android; left alone because the row is a real control.
21. ⏸ Android pad titles are 12 sp. They are readable on the scrim, but 13 sp would help at arm's length.
22. ⏸ Desktop pair-waiting screen: the "desktop ··· phone" hint sits about 300 px below the QR. A camera glyph beside the QR would say "scan with your phone" faster (`desktop/before/pair-waiting.png`).
23. ⏸ Android error text: a wrong QR shows "Not a Kön code" as plain sub-text on the Not-paired screen. The viewfinder already flashes red, so the text could go.
24. ⏸ Desktop when the window is stretched wider (a tiling WM ignores `resizable:false`; see `real-window-home.png`): there is no max-width, so the cards stretch to 900 px. This can't happen on Windows.

## Checked and fine
- **Contrast** (WCAG, measured): text/surface 14.0, dim/bg 5.9, dim/surface 5.25, accent/surface 6.8, onAccent/accent 6.8, warn/bg 8.9, error/bg 5.0. Pad chips with dark text on coral/sky/violet: 6.7 / 7.5 / 5.9. Two are under 4.5: dim/raised at 4.25 (only the disabled "soon" pill) and error/surface at 4.45 (icons only, ≥3 is the bar for icons).
- **State coverage:** every state has a hero visual. Neither app has a text-only blank screen any more, including Bluetooth unsupported / no adapter / error on desktop and loading / empty board on Android.
- **Motion:** Android animates only graphicsLayer transform/alpha (plus the allowed check-draw), and reduced motion follows `ANIMATOR_DURATION_SCALE == 0`. On desktop, reduced motion zeroes the token durations. Pad press fires on touch-down, so no latency.
- **Pairing:** one button on each side. The desktop QR breathes, shows an expiry bar and goes stale with a refresh button. The phone has a viewfinder with success and wrong-code colors, then a waiting screen.

## Owner decisions (all approved 2026-12-25, applied in the follow-up commit)
- **A. Window fit (#14) ✅** `src-tauri/src/main.rs`: `fit_size()` (pure, unit-tested) shrinks the configured 420×640 logical window to the monitor work area / DPI scale (16 px margin, floor 360×480) at startup, then re-centers. 1080p at 100/150 % is unchanged; 768p at 125 % gets 420×566.
- **B. Connected flash (#15) ✅** now an overlay on the live deck (no input consumed); the check orb fades itself out over 900 ms. Shots: `android/after2/PvConnected-a-flash.png`, `PvConnected-b-end.png`.
- **C. Gear icon ✅** kept Feather's (MIT); attribution in `design/icons/THIRD_PARTY.md`.
- **D. Pad grid (#16) ✅** `ui/PadFit.kt` `fitPads()` (unit-tested): biggest square pad for 2–6 columns that fits the deck, near-ties go to more columns, max 168 dp; under 88 dp falls back to 96 dp pads that scroll. Shots: `android/after2/PvDeck.png` (3×3), `PvDeckFew.png` (2×2), `PvDeckMany.png` (scrolls).
- **E. Small mark (#17) ✅** `res/drawable/ic_mark_small.xml` (K + lit dot, generated by `design/build-logo.mjs`) in the deck header; the green status dot is gone (the lit dot says live), a warn dot shows only if the link is down.
