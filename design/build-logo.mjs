// Logo is generated from the shape data below (hand-drawn paths, no fonts). node design/build-logo.mjs -> app-icon.png, Android launcher (adaptive + PNG fallbacks), tray PNG. Needs rsvg-convert.
// Tauri icon set: cd desktop && npx tauri icon ../design/logo/app-icon.png   (run separately, overwrites src-tauri/icons)
import { writeFileSync, readFileSync, mkdirSync } from 'node:fs';
import { execFileSync } from 'node:child_process';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, '..');
const res = join(root, 'android/app/src/main/res');
const png = (svg, out, size, extra = []) => execFileSync('rsvg-convert', [svg, '-w', size, '-h', size, ...extra, '-o', out]);


// ---- shapes (512 viewBox). Full mark: big K + small stacked ö over n. Small mark (<=48px, tray): K + one dot.
const INK = '#E8E9EC', TEAL = '#3FE0CD';
const full = {
  tx: 19, k: { w: 46, d: ['M107 135V377', 'M232 135L112 268', 'M160 215L242 377'] },
  glyph: { w: 20, d: ['M326 224a34 30 0 1 0 68 0a34 30 0 1 0 -68 0', 'M326 362V300', 'M326 334a34 34 0 0 1 68 0V362'] },
  dots: { r: 10, c: [[341, 162], [379, 162]] },
};
const small = { tx: 0, k: { w: 64, d: ['M135 125V387', 'M315 125L147 268', 'M205 219L322 387'] }, glyph: { w: 0, d: [] }, dots: { r: 30, c: [[392, 150]] } };
const mono = { ...full, k: { ...full.k, w: 52 }, glyph: { ...full.glyph, w: 28 }, dots: { r: 15, c: full.dots.c } };
const monoSmall = small;
const defs = '<defs><linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#1D2026"/><stop offset="1" stop-color="#0E0F12"/></linearGradient>' +
  '<linearGradient id="lit" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#3FE0CD"/><stop offset="1" stop-color="#1DB7A6"/></linearGradient></defs>';
const stroke = (g, c) => g.d.length ? `<path d="${g.d.join('')}" fill="none" stroke="${c}" stroke-width="${g.w}" stroke-linecap="round" stroke-linejoin="round"/>` : '';
const dotEls = (m, c) => m.dots.c.map(([x, y]) => `<circle cx="${x}" cy="${y}" r="${m.dots.r}" fill="${c}"/>`).join('');
const body = (m, ink, accent) => `<g transform="translate(${m.tx} 0)">${stroke(m.k, ink)}${stroke(m.glyph, ink)}${dotEls(m, accent)}</g>`;
const tile = '<rect width="512" height="512" rx="116" fill="url(#bg)"/>';
const svg = (inner, w = 512, h = 512) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${w} ${h}" width="${w}" height="${h}">${inner}</svg>\n`;
const L = join(here, 'logo');
writeFileSync(join(L, 'mark.svg'), svg(defs + tile + body(full, INK, 'url(#lit)')));
writeFileSync(join(L, 'mark-small.svg'), svg(defs + tile + body(small, INK, 'url(#lit)')));
writeFileSync(join(L, 'mark-mono.svg'), svg(body(mono, '#000', '#000')));
writeFileSync(join(L, 'mark-mono-small.svg'), svg(body(monoSmall, '#000', '#000')));
// wordmark: tile + "Kön" drawn horizontally from the same strokes
const wm = `<g transform="translate(560 0)">${stroke({ w: 46, d: ['M30 135V377', 'M155 135L35 268', 'M83 215L165 377'] }, INK)}` +
  stroke({ w: 34, d: ['M243 300a44 62 0 1 0 88 0a44 62 0 1 0 -88 0', 'M390 377V232', 'M390 274a42 42 0 0 1 84 0V377'] }, INK) +
  `<circle cx="264" cy="188" r="13" fill="url(#lit)"/><circle cx="310" cy="188" r="13" fill="url(#lit)"/></g>`;
writeFileSync(join(L, 'wordmark.svg'), svg(defs + tile + body(full, INK, 'url(#lit)') + wm, 1140, 512));

png(join(L, 'mark.svg'), join(L, 'app-icon.png'), 1024);

// Android launcher PNG fallbacks (legacy; minSdk 26 uses the adaptive icon). Small mark where the full one is illegible.
for (const [d, s] of Object.entries({ mdpi: 48, hdpi: 72, xhdpi: 96, xxhdpi: 144, xxxhdpi: 192 })) {
  mkdirSync(join(res, `mipmap-${d}`), { recursive: true });
  png(join(L, s <= 72 ? 'mark-small.svg' : 'mark.svg'), join(res, `mipmap-${d}/ic_launcher.png`), s);
}

// Adaptive icon: 108dp canvas; mark content (x 61..433, y 112..412 in 512 units) scaled into the 66dp safe zone.
const S = 0.17, TX = 54 - 247 * S, TY = 54 - 262 * S;
const vpath = (d, a) => `        <path android:pathData="${d}" ${a} android:strokeLineCap="round" android:strokeLineJoin="round"/>`;
const vstroke = (g, c) => g.d.length ? vpath(g.d.join(''), `android:strokeColor="${c}" android:strokeWidth="${g.w}"`) : '';
const vdots = (m, c) => m.dots.c.map(([x, y]) => vpath(`M${x - m.dots.r} ${y}a${m.dots.r} ${m.dots.r} 0 1 0 ${2 * m.dots.r} 0a${m.dots.r} ${m.dots.r} 0 1 0 ${-2 * m.dots.r} 0`, `android:fillColor="${c}"`)).join('\n');
const grp = (m, ink, accent) => `    <group android:scaleX="${S}" android:scaleY="${S}" android:translateX="${(TX + m.tx * S).toFixed(2)}" android:translateY="${TY.toFixed(2)}">\n${[vstroke(m.k, ink), vstroke(m.glyph, ink), vdots(m, accent)].filter(Boolean).join('\n')}\n    </group>`;
const vec = inner => `<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">\n${inner}\n</vector>\n`;
const draw = join(res, 'drawable');
writeFileSync(join(draw, 'ic_launcher_foreground.xml'), vec(grp(full, '#FFE8E9EC', '#FF3FE0CD')));
writeFileSync(join(draw, 'ic_launcher_monochrome.xml'), vec(grp(mono, '#FF000000', '#FF000000')));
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

// Tray: white K+dot on transparent (the ö/n are illegible at tray size)
const tray = join(root, 'desktop/src-tauri/icons/tray.png');
const tmp = join(L, '.tray.svg'); writeFileSync(tmp, readFileSync(join(L, 'mark-mono-small.svg'), 'utf8').replaceAll('#000', '#fff'));
png(tmp, tray, 64); execFileSync('rm', [tmp]);

// Windows .ico: 16/32 = small K+dot, 48/256 = full mark (PNG-compressed entries). Run AFTER `tauri icon`, which overwrites it.
const sizesIco = [[16, 'mark-small.svg'], [32, 'mark-small.svg'], [48, 'mark.svg'], [256, 'mark.svg']];
const imgs = sizesIco.map(([z, f]) => { const o = join(L, `.ico${z}.png`); png(join(L, f), o, z); const b = readFileSync(o); execFileSync('rm', [o]); return [z, b]; });
const hdr = Buffer.alloc(6 + 16 * imgs.length); hdr.writeUInt16LE(1, 2); hdr.writeUInt16LE(imgs.length, 4);
let off = hdr.length;
imgs.forEach(([z, b], i) => { const e = 6 + 16 * i; hdr[e] = z === 256 ? 0 : z; hdr[e + 1] = z === 256 ? 0 : z; hdr.writeUInt16LE(1, e + 4); hdr.writeUInt16LE(32, e + 6); hdr.writeUInt32LE(b.length, e + 8); hdr.writeUInt32LE(off, e + 12); off += b.length; });
writeFileSync(join(root, 'desktop/src-tauri/icons/icon.ico'), Buffer.concat([hdr, ...imgs.map(([, b]) => b)]));
console.log('logo assets built');
