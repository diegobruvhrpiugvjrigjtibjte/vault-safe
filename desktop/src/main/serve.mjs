// vsafe://app/… : the only address the window can load. Serves the interface and the items of the safe, decrypted block
// by block in memory while they are being shown. Nothing decrypted is written to the disk.
import fs from 'node:fs';
import path from 'node:path';
import { ID } from '../core/store.mjs';

export const CSP = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self'; img-src 'self' blob:; media-src 'self' blob:; font-src 'self'; connect-src 'self'; worker-src 'self'; form-action 'none'; base-uri 'none'; frame-ancestors 'none'";
const TYPES = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2', '.wasm': 'application/wasm', '.bcmap': 'application/octet-stream', '.ttf': 'font/ttf', '.pfb': 'application/octet-stream', '.icc': 'application/octet-stream' };
// Everything else is sent as plain bytes: a web page kept in the safe can never run as a page.
const SHOWN = new Set(['image/jpeg', 'image/png', 'image/webp', 'image/gif', 'image/bmp', 'image/avif', 'image/svg+xml', 'video/mp4', 'video/webm', 'video/3gpp', 'audio/mpeg', 'audio/mp4', 'audio/aac', 'audio/wav', 'audio/x-wav', 'audio/ogg', 'audio/opus', 'audio/flac', 'audio/webm']);
const ALIAS = { 'image/jpg': 'image/jpeg', 'video/quicktime': 'video/mp4', 'video/x-m4v': 'video/mp4', 'video/x-matroska': 'video/webm', 'audio/x-m4a': 'audio/mp4', 'audio/mp3': 'audio/mpeg' };
const plain = (status) => new Response('', { status, headers: { 'content-security-policy': CSP } });

export function serve({ uiDir, store }) {
  const files = new Map();
  const walk = (dir, prefix) => { for (const e of fs.readdirSync(dir, { withFileTypes: true })) { const p = path.join(dir, e.name); if (e.isDirectory()) walk(p, `${prefix}${e.name}/`); else files.set(`${prefix}${e.name}`, p); } };
  walk(uiDir, '/');
  const readers = new Map(); // "i/<id>" -> { reader: Promise, busy, used }

  const release = (key) => { const r = readers.get(key); if (!r) return; readers.delete(key); r.reader.then((x) => x.close(), () => {}); };
  const timer = setInterval(() => { for (const [k, r] of readers) if (!r.busy && Date.now() - r.used > 20000) release(k); }, 5000); timer.unref?.();

  async function item(kind, id, range) {
    if (!store.isOpen || !ID.test(id) || !store.find(id)) return plain(404);
    const key = `${kind}/${id}`; const it = store.find(id);
    let r = readers.get(key);
    if (!r) { r = { reader: kind === 't' ? store.thumbReader(id) : store.reader(id), busy: 0, used: Date.now() }; readers.set(key, r); }
    r.busy += 1; r.used = Date.now();
    const done = () => { r.busy -= 1; r.used = Date.now(); };
    let reader; try { reader = await r.reader; } catch { done(); release(key); return plain(404); }
    const size = reader.size; let from = 0; let to = size; let status = 200;
    const m = /^bytes=(\d*)-(\d*)$/.exec(range || '');
    if (m && (m[1] || m[2])) {
      if (m[1]) { from = Number(m[1]); to = m[2] ? Math.min(size, Number(m[2]) + 1) : size; } else from = Math.max(0, size - Number(m[2]));
      if (from >= size || from >= to) { done(); return new Response('', { status: 416, headers: { 'content-range': `bytes */${size}` } }); }
      status = 206;
    }
    let mime = kind === 't' ? 'image/jpeg' : ALIAS[it.mime.toLowerCase()] || it.mime.toLowerCase(); if (!SHOWN.has(mime)) mime = 'application/octet-stream';
    const source = reader.stream(from, to); let over = false; const end = () => { if (!over) { over = true; done(); } };
    const body = new ReadableStream({
      async pull(c) { try { const { value, done: last } = await source.next(); if (last) { end(); c.close(); } else c.enqueue(new Uint8Array(value.buffer, value.byteOffset, value.length)); } catch (e) { end(); c.error(e); } },
      async cancel() { end(); await source.return?.(); },
    }, { highWaterMark: 1 });
    const headers = { 'content-type': mime, 'content-length': String(to - from), 'accept-ranges': 'bytes', 'cache-control': 'no-store', 'x-content-type-options': 'nosniff', 'content-security-policy': "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox" };
    if (status === 206) headers['content-range'] = `bytes ${from}-${to - 1}/${size}`;
    return new Response(body, { status, headers });
  }

  return {
    async handle(request) {
      const url = new URL(request.url); if (url.host !== 'app' || request.method !== 'GET') return plain(404);
      const m = /^\/([it])\/([0-9a-f]{32})$/.exec(url.pathname);
      if (m) return item(m[1], m[2], request.headers.get('range'));
      const file = files.get(url.pathname === '/' ? '/index.html' : url.pathname); if (!file) return plain(404);
      return new Response(await fs.promises.readFile(file), { headers: { 'content-type': TYPES[path.extname(file)] || 'application/octet-stream', 'x-content-type-options': 'nosniff', 'content-security-policy': CSP, 'cache-control': 'no-store', 'cross-origin-opener-policy': 'same-origin' } });
    },
    forget(id) { release(`i/${id}`); release(`t/${id}`); },
    closeAll() { for (const k of [...readers.keys()]) release(k); },
  };
}
