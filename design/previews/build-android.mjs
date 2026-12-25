// node design/previews/build-android.mjs -> design/previews/android.html (self-contained; tokens, icons, logo inlined)
import { readFileSync, writeFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
const here = dirname(fileURLToPath(import.meta.url)), d = join(here, '..');
const tokens = JSON.parse(readFileSync(join(d, 'tokens.json'), 'utf8'));
const icons = {};
for (const f of readdirSync(join(d, 'icons')).filter(f => f.endsWith('.svg')))
  icons[f.slice(0, -4)] = readFileSync(join(d, 'icons', f), 'utf8').replace(/^<svg[^>]*>/, '').replace(/<\/svg>\s*$/, '');
// PROPOSED additions (same grid/stroke); not in design/icons yet. Flagged "new" in the preview.
const proposed = {
  'arrow-right': '<path d="M5 12h14M13 6l6 6-6 6"/>',
  close: '<path d="M6 6l12 12M18 6L6 18"/>',
  camera: '<path d="M4 8.5A1.5 1.5 0 0 1 5.5 7H8l1.5-2.5h5L16 7h2.5A1.5 1.5 0 0 1 20 8.5v9a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 17.5z"/><circle cx="12" cy="13" r="3.5"/>',
  'bluetooth-off': '<path d="M7 7.5l10 9-5 4.5V3l5 4.5-3 2.7M4 4l16 16"/>',
  eye: '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="3"/>',
  lock: '<rect x="5" y="11" width="14" height="9.5" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
};
const all = { ...Object.fromEntries(Object.entries(icons).map(([k, v]) => [k, { svg: v, isNew: false }])),
  ...Object.fromEntries(Object.entries(proposed).map(([k, v]) => [k, { svg: v, isNew: true }])) };
const fit = s => s.replace('width="512" height="512"', 'width="100%" height="100%"');
const logo = fit(readFileSync(join(d, 'logo/mark.svg'), 'utf8')), logoSmall = fit(readFileSync(join(d, 'logo/mark-small.svg'), 'utf8'));
const css = ':root{' + Object.entries(tokens.color).map(([k, v]) => `--${k.replace(/[A-Z]/g, m => '-' + m.toLowerCase())}:${v}`).join(';') + ';'
  + Object.entries(tokens.space).map(([k, v]) => `--sp-${k}:${v}px`).join(';') + ';'
  + Object.entries(tokens.radius).map(([k, v]) => `--r-${k}:${v}px`).join(';') + ';'
  + `--dur-fast:${tokens.motion.durFast}ms;--dur-med:${tokens.motion.durMed}ms;--dur-hold:${tokens.motion.durHold}ms;`
  + `--ease-out:cubic-bezier(${tokens.motion.easeOut});--ease-in-out:cubic-bezier(${tokens.motion.easeInOut})}`;
let t = readFileSync(join(here, 'android.tpl.html'), 'utf8');
t = t.replace('/*TOKENS*/', css).replace('/*ICONS*/', 'const ICONS=' + JSON.stringify(all) + ';const LOGO=' + JSON.stringify(logo) + ';const LOGO_S=' + JSON.stringify(logoSmall) + ';')
  .replace('/*PADS*/', JSON.stringify(['padCoral', 'padAmber', 'padLime', 'padSky', 'padViolet', 'padPink']));
writeFileSync(join(here, 'android.html'), t);
console.log('android.html', t.length, 'bytes');
