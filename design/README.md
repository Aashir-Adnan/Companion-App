# Kön design system

1. **Look**: dark physical deck. Surfaces `bg #0E0F12` < `surface #1A1C21` < `raised #2A2D34`; text `#E8E9EC`, dim `#8A8F99`.
2. **One accent**: teal `#1DB7A6` (bright `#3FE0CD`), the lit pad of the logo. It means "active / connected / primary". Never decorative.
3. **Pad colors** (`pad*` tokens) only color soundboard pads / module tiles. Status: `success` `warn` `error`.
4. **Spacing** scale 4/8/12/16/24/32 (xs..xxl); radii 8/12/20/pill. No other values.
5. **Icons over text**: 24px grid, 2px stroke, round caps, `currentColor`. Max ~3 text items per screen; every button is an icon (add a label only if the icon is ambiguous).
6. **Icon sizes**: 24 default, 20 dense, 32+ hero. Tint with text/dim/accent; error/warn only for those states.
7. **Motion**: durations fast 120 / med 240 / hold 600 ms; easings `easeOut`, `easeInOut`. Transform + opacity only, reduced-motion respected (see `.claude/rules/motion.md`).
8. **Logo**: "Kön" = big K + small stacked ö over n; teal ö dots. `logo/mark.svg` (app icon, headers, >=48px), `mark-small.svg` (K + one dot, for 16-32px), `mark-mono.svg` / `mark-mono-small.svg` (Android themed icon; tray uses the small one), `wordmark.svg`. Pure paths, no fonts. Clear space 1/8 mark width. File names use ASCII "Kon".
9. **Not soundboard-only**: the mark is "pads + signal". Future modules get a module icon in the same style, not a new brand.
10. **Source of truth**: `tokens.json` and `icons/*.svg`. Never edit generated files (`Tokens.kt`, `tokens.css`, `ic_*.xml`, `icons.svg`).

## Regenerate
```
node design/build-tokens.mjs   # android/.../ui/theme/Tokens.kt, desktop/ui/tokens.css
node design/build-icons.mjs    # android res/drawable/ic_*.xml, desktop/ui/icons.svg
cd desktop && npx tauri icon ../design/logo/app-icon.png && rm -rf src-tauri/icons/{android,ios} && cd ..   # Tauri icon set (overwrites icon.ico)
node design/build-logo.mjs     # run AFTER tauri icon: logo SVGs, app-icon.png, Android launcher, tray.png, Windows icon.ico (16/32 = K+dot, 48/256 = full)
```
Use icons: Android `painterResource(R.drawable.ic_play)` + `Icon(tint=...)`; desktop `<svg class="i"><use href="icons.svg#i-play"/></svg>` (inline the sprite or serve it same-origin). `desktop/ui/tokens.css` is generated but not yet linked from `index.html`; the screen revamp does that.
Previews: `design/preview/*.png`.
