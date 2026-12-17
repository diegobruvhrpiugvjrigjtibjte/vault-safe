// Apre con il motore del sito (src/engine/vault-engine.mjs) i file .vault esportati dalla cassaforte
// nelle prove Java (app/build/safe-vectors). Uso: node scripts/interop.mjs
import { readFileSync } from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const site = path.resolve(root, '..', 'UPLOAD-CLOUDFLARE-FLAT-20260707-WINDOWS-SECURITY-NOADID-OK');
const engine = await import(pathToFileURL(path.join(site, 'src/engine/vault-engine.mjs')).href);
const dir = path.join(root, 'app/build/safe-vectors');
const expected = readFileSync(path.join(dir, 'expected.txt'));
let ok = 0;

const pw = await engine.decryptPasswordVault(readFileSync(path.join(dir, 'safe-export.vault')), 'export password 1');
const pwBytes = Buffer.from(pw.bytes ?? pw.data ?? pw.plaintext);
if (!pwBytes.equals(expected)) throw new Error('password vault: content differs');
console.log('password vault OK', pw.meta?.fileName ?? pw.fileName ?? '');
ok++;

const pq = await engine.openPostQuantum(readFileSync(path.join(dir, 'safe-export-pq.vault')),
  readFileSync(path.join(dir, 'safe-key.vspriv'), 'utf8'), 'key password 123');
const pqBytes = Buffer.from(pq.bytes ?? pq.data ?? pq.plaintext);
if (!pqBytes.equals(expected)) throw new Error('post-quantum vault: content differs');
console.log('post-quantum vault OK', pq.meta?.fileName ?? pq.fileName ?? '');
ok++;
console.log(`${ok}/2 OK`);
