// .vsafe backups: a ZIP of the files exactly as they are on disk (already encrypted) + the keyring without the
// methods tied to this computer. Readable by the Android app and the other way round.
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { pipeline } from 'node:stream/promises';
import yauzl from 'yauzl';
import { SafeStore } from './store.mjs';
import { SafeError, rename } from './util.mjs';

const BIG = 0xffffffff;
/** ZIP with stored entries whose sizes are in the local header: Android reads it as a stream. ZIP64 only when needed. */
class ZipWriter {
  constructor(h) { this.h = h; this.pos = 0; this.entries = []; }
  async #put(b, at) {
    let o = 0; const base = at ?? this.pos;
    while (o < b.length) o += (await this.h.write(b, o, b.length - o, base + o)).bytesWritten;
    if (at === undefined) this.pos += b.length;
  }
  async add(name, size, source, onBytes) {
    const start = this.pos; const n = Buffer.from(name, 'utf8'); const big = size >= BIG;
    const head = Buffer.alloc(30);
    head.writeUInt32LE(0x04034b50, 0); head.writeUInt16LE(big ? 45 : 20, 4); head.writeUInt16LE(0x0800, 6); head.writeUInt16LE(0x21, 12);
    head.writeUInt32LE(big ? BIG : size, 18); head.writeUInt32LE(big ? BIG : size, 22); head.writeUInt16LE(n.length, 26);
    const extra = Buffer.alloc(big ? 20 : 0);
    if (big) { extra.writeUInt16LE(1, 0); extra.writeUInt16LE(16, 2); extra.writeBigUInt64LE(BigInt(size), 4); extra.writeBigUInt64LE(BigInt(size), 12); }
    head.writeUInt16LE(extra.length, 28);
    await this.#put(Buffer.concat([head, n, extra]));
    let crc = 0; let total = 0;
    for await (const b of source) { crc = zlib.crc32(b, crc); total += b.length; await this.#put(b); onBytes?.(b.length); }
    if (total !== size) throw new SafeError('io', 'A file changed while it was being read.');
    const c = Buffer.alloc(4); c.writeUInt32LE(crc >>> 0); await this.#put(c, start + 14);
    this.entries.push({ n, size, crc: crc >>> 0, start });
  }
  async end() {
    const start = this.pos;
    for (const e of this.entries) {
      const bigS = e.size >= BIG; const bigO = e.start >= BIG; const x = [];
      if (bigS) x.push(e.size, e.size);
      if (bigO) x.push(e.start);
      const extra = Buffer.alloc(x.length ? 4 + x.length * 8 : 0);
      if (x.length) { extra.writeUInt16LE(1, 0); extra.writeUInt16LE(x.length * 8, 2); x.forEach((v, i) => extra.writeBigUInt64LE(BigInt(v), 4 + i * 8)); }
      const c = Buffer.alloc(46);
      c.writeUInt32LE(0x02014b50, 0); c.writeUInt16LE(45, 4); c.writeUInt16LE(x.length ? 45 : 20, 6); c.writeUInt16LE(0x0800, 8); c.writeUInt16LE(0x21, 14);
      c.writeUInt32LE(e.crc, 16); c.writeUInt32LE(bigS ? BIG : e.size, 20); c.writeUInt32LE(bigS ? BIG : e.size, 24);
      c.writeUInt16LE(e.n.length, 28); c.writeUInt16LE(extra.length, 30); c.writeUInt32LE(bigO ? BIG : e.start, 42);
      await this.#put(Buffer.concat([c, e.n, extra]));
    }
    const size = this.pos - start; const count = this.entries.length;
    if (count >= 0xffff || start >= BIG || size >= BIG) {
      const at = this.pos; const z = Buffer.alloc(76);
      z.writeUInt32LE(0x06064b50, 0); z.writeBigUInt64LE(44n, 4); z.writeUInt16LE(45, 12); z.writeUInt16LE(45, 14);
      z.writeBigUInt64LE(BigInt(count), 24); z.writeBigUInt64LE(BigInt(count), 32); z.writeBigUInt64LE(BigInt(size), 40); z.writeBigUInt64LE(BigInt(start), 48);
      z.writeUInt32LE(0x07064b50, 56); z.writeBigUInt64LE(BigInt(at), 64); z.writeUInt32LE(1, 72);
      await this.#put(z);
    }
    const e = Buffer.alloc(22); const n = Math.min(count, 0xffff);
    e.writeUInt32LE(0x06054b50, 0); e.writeUInt16LE(n, 8); e.writeUInt16LE(n, 10); e.writeUInt32LE(Math.min(size, BIG), 12); e.writeUInt32LE(Math.min(start, BIG), 16);
    await this.#put(e);
  }
}

export async function writeBackup(store, file, onProgress) {
  if (!store.isOpen) throw new SafeError('locked');
  await store.saveIndex();
  const items = [...store.items]; const files = []; let total = 1;
  const text = (s) => Buffer.from(s, 'utf8');
  files.push(['vault-safe-backup.json', text(JSON.stringify({ format: 'vault-safe-backup', version: 1, app: 'Vault Safe', created: Date.now(), items: items.length }, null, 2))]);
  files.push(['keyring.json', text(JSON.stringify(store.keyring.portable().json))]);
  files.push(['index.bin', await fs.promises.readFile(store.path('index.bin'))]);
  for (const it of items) {
    for (const [name, f] of [[`items/${it.id}.vss`, store.itemFile(it.id)], [`thumbs/${it.id}.vss`, store.thumbFile(it.id)]]) {
      if (name.startsWith('thumbs/') && !fs.existsSync(f)) continue;
      const { size } = await fs.promises.stat(f); files.push([name, f, size]); total += size;
    }
  }
  const tmp = `${file}.${process.pid}.part`; const h = await fs.promises.open(tmp, 'w', 0o600); let ok = false; let done = 0;
  try {
    const zip = new ZipWriter(h);
    for (const [name, what, size] of files) {
      if (Buffer.isBuffer(what)) await zip.add(name, what.length, [what]);
      else await zip.add(name, size, fs.createReadStream(what, { highWaterMark: 1 << 20 }), (n) => { done += n; onProgress?.(done / total); });
    }
    await zip.end(); await h.sync(); ok = true;
  } finally { await h.close(); if (!ok) await fs.promises.rm(tmp, { force: true }); }
  await rename(tmp, file);
  return items.length;
}

/** Unpacks into an empty folder. Only the expected names are accepted, so nothing can be written elsewhere. */
export async function extractBackup(file, into, onProgress) {
  await fs.promises.rm(into, { recursive: true, force: true });
  for (const d of ['items', 'thumbs']) await fs.promises.mkdir(path.join(into, d), { recursive: true, mode: 0o700 });
  const bad = () => new SafeError('notBackup', 'This is not a Vault Safe backup.');
  const zip = await new Promise((res, rej) => { yauzl.open(file, { lazyEntries: true, autoClose: false }, (e, z) => (e ? rej(bad()) : res(z))); });
  const seen = new Set(); let n = 0;
  try {
    await new Promise((resolve, reject) => {
      zip.on('error', () => reject(bad())); zip.on('end', resolve);
      zip.on('entry', (e) => {
        const name = e.fileName;
        const small = name === 'vault-safe-backup.json' || name === 'keyring.json';
        if (!(small || name === 'index.bin' || /^(items|thumbs)\/[0-9a-f]{32}\.vss$/.test(name)) || seen.has(name)) { zip.readEntry(); return; }
        if (small && e.uncompressedSize > 1 << 20) { reject(bad()); return; }
        // encrypted data does not shrink: a much bigger result is a trap made to fill the disk
        if (!small && e.uncompressedSize > e.compressedSize * 1.05 + 65536) { reject(bad()); return; }
        seen.add(name);
        zip.openReadStream(e, (err, s) => {
          if (err) { reject(bad()); return; }
          pipeline(s, fs.createWriteStream(path.join(into, name), { flags: 'wx', mode: 0o600 }))
            .then(() => { n += 1; onProgress?.(n / zip.entryCount); zip.readEntry(); }).catch(reject);
        });
      });
      zip.readEntry();
    });
  } finally { zip.close(); }
  if (!seen.has('vault-safe-backup.json') || !seen.has('keyring.json')) throw bad();
  let m; try { m = JSON.parse(await fs.promises.readFile(path.join(into, 'vault-safe-backup.json'), 'utf8')); } catch { throw bad(); }
  if (m?.format !== 'vault-safe-backup') throw bad();
}

export async function openExtracted(dir, password, tools) {
  const src = new SafeStore(dir, { ...tools, binder: null });
  await src.loadKeyring();
  src.keyring = src.keyring.portable(); // whatever else a file may claim, only the password counts here
  const mk = await src.keyring.openPassword(password);
  try { await src.open(mk); } finally { mk.fill(0); }
  return src;
}

/** Every item encrypted again with the keys of the target; the ones already there are skipped. */
export async function mergeBackup(src, target, onProgress) {
  let added = 0; let i = 0; const same = src.keyring.safeId === target.keyring.safeId;
  try {
    for (const it of src.items) {
      i += 1; if (same && target.find(it.id)) continue;
      let thumb = null;
      if (it.thumb) { try { const t = await src.thumbReader(it.id); try { thumb = await t.readAll(4 << 20); } finally { await t.close(); } } catch { /* made again when shown */ } }
      const r = await src.reader(it.id);
      try {
        await target.add(r.stream(), { name: it.name, mime: it.mime, details: it, thumb, save: false, onProgress: (n) => onProgress?.((i - 1 + (r.size ? n / r.size : 1)) / src.items.length) });
      } finally { await r.close(); }
      added += 1;
    }
  } finally { if (target.isOpen) await target.saveIndex(); }
  return added;
}

/** New computer: the backup becomes the safe. */
export async function adoptBackup(src, dir) {
  if (fs.existsSync(path.join(dir, 'keyring.json'))) throw new SafeError('invalid', 'A safe already exists.');
  await fs.promises.mkdir(path.dirname(dir), { recursive: true });
  await src.saveKeyring();
  await fs.promises.rm(path.join(src.dir, 'vault-safe-backup.json'), { force: true });
  await fs.promises.rm(dir, { recursive: true, force: true });
  await rename(src.dir, dir);
}
