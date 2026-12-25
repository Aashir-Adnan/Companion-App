// node design/previews/build-desktop-preview.mjs -> design/previews/desktop.html (self-contained: real tokens, icons, logo inlined)
import { readFileSync, writeFileSync } from 'node:fs';
const r = (p) => readFileSync(new URL('../../' + p, import.meta.url), 'utf8');
const b64 = (p) => Buffer.from(readFileSync(new URL('../../' + p, import.meta.url))).toString('base64');
const out = r('design/previews/desktop.src.html')
  .replace('/*TOKENS*/', r('desktop/ui/tokens.css')).replace('/*FUI*/', r('design/previews/vendor/fui-core.js') + '\n' + r('design/previews/vendor/fui-dom.js')).replace('<!--SPRITE-->', r('desktop/ui/icons.svg'))
  .replaceAll('{{MARKSMALL}}', b64('design/logo/mark-small.svg')).replaceAll('{{MARK}}', b64('design/logo/mark.svg'));
writeFileSync(new URL('./desktop.html', import.meta.url), out);
