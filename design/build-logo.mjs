// node design/build-logo.mjs -> app-icon.png, Android launcher (adaptive + PNG fallbacks), tray PNG. Needs rsvg-convert.
// Tauri icon set: cd desktop && npx tauri icon ../design/logo/app-icon.png   (run separately, overwrites src-tauri/icons)
import { writeFileSync, readFileSync, mkdirSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, '..');
const res = join(root, 'android/app/src/main/res');
const png = (svg, out, size, extra = []) => execFileSync('rsvg-convert', [svg, '-w', size, '-h', size, ...extra, '-o', out]);

png(join(here, 'logo/mark.svg'), join(here, 'logo/app-icon.png'), 1024);

// Android launcher PNG fallbacks (legacy; minSdk 26 uses the adaptive icon)
for (const [d, s] of Object.entries({ mdpi: 48, hdpi: 72, xhdpi: 96, xxhdpi: 144, xxxhdpi: 192 })) {
  mkdirSync(join(res, `mipmap-${d}`), { recursive: true });
  png(join(here, 'logo/mark.svg'), join(res, `mipmap-${d}/ic_launcher.png`), s);
}

// Adaptive icon: 108dp canvas, mark scaled into the 66dp safe zone. Mark units are the 512 viewBox.
const rr = (x, y, w, r) => `M${x + r} ${y}h${w - 2 * r}a${r} ${r} 0 0 1 ${r} ${r}v${w - 2 * r}a${r} ${r} 0 0 1 ${-r} ${r}h${-(w - 2 * r)}a${r} ${r} 0 0 1 ${-r} ${-r}v${-(w - 2 * r)}a${r} ${r} 0 0 1 ${r} ${-r}z`;
const S = 0.158, TX = 12, TY = 12.6;
const grp = body => `    <group android:scaleX="${S}" android:scaleY="${S}" android:translateX="${TX}" android:translateY="${TY}">\n${body}\n    </group>`;
const fill = (d, c) => `        <path android:pathData="${d}" android:fillColor="${c}"/>`;
const arc = (d, c, w, a = 1) => `        <path android:pathData="${d}" android:strokeColor="${c}" android:strokeWidth="${w}" android:strokeAlpha="${a}" android:strokeLineCap="round"/>`;
const vec = inner => `<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n${inner}\n</vector>\n`;
const draw = join(res, 'drawable');
writeFileSync(join(draw, 'ic_launcher_foreground.xml'), vec(grp([
  fill(rr(76, 156, 140, 30), '#FF2A2D34'), fill(rr(232, 156, 140, 30), '#FF1DB7A6'),
  fill(rr(76, 312, 140, 30), '#FF2A2D34'), fill(rr(232, 312, 140, 30), '#FF2A2D34'),
  arc('M376 112a44 44 0 0 1 44 44', '#FF3FE0CD', 22), arc('M376 66a90 90 0 0 1 90 90', '#FF3FE0CD', 22, 0.6)].join('\n'))));
writeFileSync(join(draw, 'ic_launcher_monochrome.xml'), vec(grp([
  fill(rr(232, 156, 140, 30), '#FF000000'),
  ...[[91, 171], [91, 327], [247, 327]].map(([x, y]) => `        <path android:pathData="${rr(x, y, 110, 24)}" android:strokeColor="#FF000000" android:strokeWidth="30"/>`),
  arc('M376 112a44 44 0 0 1 44 44', '#FF000000', 30), arc('M376 62a94 94 0 0 1 94 94', '#FF000000', 30)].join('\n'))));
writeFileSync(join(draw, 'ic_launcher_background.xml'),
  vec('    <path android:pathData="M0 0h108v108H0z" android:fillColor="#FF14171C"/>'));
mkdirSync(join(res, 'mipmap-anydpi-v26'), { recursive: true });
const adaptive = `<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background"/>
    <foreground android:drawable="@drawable/ic_launcher_foreground"/>
    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>
</adaptive-icon>
`;
writeFileSync(join(res, 'mipmap-anydpi-v26/ic_launcher.xml'), adaptive);
writeFileSync(join(res, 'mipmap-anydpi-v26/ic_launcher_round.xml'), adaptive);

// Tray: white mono on transparent
const tray = join(root, 'desktop/src-tauri/icons/tray.png');
const mono = readFileSync(join(here, 'logo/mark-mono.svg'), 'utf8').replaceAll('#000', '#fff');
const tmp = join(here, 'logo/.tray.svg'); writeFileSync(tmp, mono);
png(tmp, tray, 64); execFileSync('rm', [tmp]);
console.log('logo assets built');
