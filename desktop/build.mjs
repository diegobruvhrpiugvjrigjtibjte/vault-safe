// Puts the app together in app/: main process, worker, window. No minifying: what runs is what can be read.
import { build } from 'esbuild';
import fs from 'node:fs';
import path from 'node:path';

const out = 'app'; const pkg = JSON.parse(fs.readFileSync('package.json', 'utf8'));
fs.mkdirSync(`${out}/ui/fonts`, { recursive: true });
const node = { bundle: true, platform: 'node', format: 'cjs', target: 'node24', external: ['electron'], legalComments: 'eof', charset: 'utf8' };
await build({ ...node, entryPoints: ['src/main/main.mjs'], outfile: `${out}/main.cjs`, define: { __VERSION__: JSON.stringify(pkg.version) } });
await build({ ...node, entryPoints: ['src/core/heavy.mjs'], outfile: `${out}/heavy.cjs` });
fs.copyFileSync('src/main/preload.cjs', `${out}/preload.cjs`);
await build({ entryPoints: ['src/ui/app.js'], outfile: `${out}/ui/app.js`, bundle: true, platform: 'browser', format: 'iife', target: 'chrome140', charset: 'utf8', external: ['/heif.mjs', '/pdf/*'] });
await build({ entryPoints: ['src/ui/style.css'], outfile: `${out}/ui/style.css`, bundle: true, external: ['/fonts/*'], target: 'chrome140' });
for (const f of ['index.html', 'snow.js', 'logo.svg']) fs.copyFileSync(`src/ui/${f}`, `${out}/ui/${f}`);
for (const f of fs.readdirSync('build').filter((n) => n.startsWith('inter'))) fs.copyFileSync(`build/${f}`, `${out}/ui/fonts/${f}`);
if (fs.existsSync('build/icon.png')) fs.copyFileSync('build/icon.png', `${out}/ui/icon.png`);
fs.copyFileSync('node_modules/libheif-js/libheif-wasm/libheif-bundle.mjs', `${out}/ui/heif.mjs`);
const pdf = 'node_modules/pdfjs-dist'; fs.mkdirSync(`${out}/ui/pdf`, { recursive: true });
for (const f of ['pdf.min.mjs', 'pdf.worker.min.mjs']) fs.copyFileSync(`${pdf}/build/${f}`, `${out}/ui/pdf/${f}`);
for (const d of ['cmaps', 'standard_fonts', 'wasm', 'iccs']) fs.cpSync(`${pdf}/${d}`, `${out}/ui/pdf/${d}`, { recursive: true });

// licences of what is inside
const licence = (name) => { const dir = `node_modules/${name}`; const p = JSON.parse(fs.readFileSync(`${dir}/package.json`, 'utf8')); const file = fs.readdirSync(dir).find((n) => /^licen[sc]e/i.test(n)); return `${'='.repeat(78)}\n${name} ${p.version} (${p.license})\n${p.homepage || ''}\n\n${file ? fs.readFileSync(path.join(dir, file), 'utf8').trim() : ''}\n`; };
fs.writeFileSync(`${out}/THIRD-PARTY.txt`, `Vault Safe contains these open source parts. The licences of Electron and Chromium are in LICENSE and LICENSES.chromium.html.\nThe fonts are Inter (SIL Open Font License, see ui/fonts/inter-LICENSE.txt).\nlibheif-js is used as a separate, replaceable file (ui/heif.mjs).\n\n${['hash-wasm', '@noble/curves', '@noble/hashes', '@noble/post-quantum', 'pdfjs-dist', 'libheif-js', 'yauzl'].map(licence).join('\n')}`);
fs.writeFileSync(`${out}/package.json`, JSON.stringify({ name: 'vault-safe', productName: 'Vault Safe', version: pkg.version, main: 'main.cjs', author: pkg.author, license: pkg.license }, null, 2));
console.log(`app/ ready, version ${pkg.version}`);
