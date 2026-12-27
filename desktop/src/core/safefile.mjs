// VSSAFE01, the encrypted file format of the safe (../FORMAT.md). Byte-compatible with SafeFile.java.
//   0 "VSSAFE01" | 8 block size u32 | 12 nonce prefix (8) | 20 metadata length u32 | 24 metadata | blocks
import fs from 'node:fs';
import { SafeError, random, seal, open, wipe } from './util.mjs';

export const MAGIC = Buffer.from('VSSAFE01', 'ascii');
export const CHUNK = 256 * 1024;
const TAG = 16; const FIXED = 24; const MAX_META = 64 * 1024;

const nonce = (prefix, index) => { const n = Buffer.alloc(12); prefix.copy(n); n.writeUInt32BE(index, 8); return n; };
const blockAad = (fixed, index, last) => { const a = Buffer.alloc(FIXED + 5); fixed.copy(a); a.writeUInt32BE(index, FIXED); a[FIXED + 4] = last ? 1 : 0; return a; };

/** Cuts any source (Buffer or async iterable of buffers) into blocks of exactly CHUNK bytes. */
async function* blocks(source) {
  if (source instanceof Uint8Array) {
    const b = Buffer.from(source.buffer, source.byteOffset, source.byteLength);
    for (let i = 0; i < b.length; i += CHUNK) yield b.subarray(i, Math.min(b.length, i + CHUNK));
    return;
  }
  const buf = Buffer.allocUnsafe(CHUNK); let n = 0;
  for await (const part of source) {
    let o = 0;
    while (o < part.length) {
      const k = Math.min(CHUNK - n, part.length - o);
      part.copy(buf, n, o, o + k); n += k; o += k;
      if (n === CHUNK) { yield Buffer.from(buf); n = 0; }
    }
  }
  if (n) yield Buffer.from(buf.subarray(0, n));
  buf.fill(0);
}

/** Encrypts source into file (which must not exist). onProgress(bytes) may throw to cancel. Returns the plain size. */
export async function writeSafeFile(source, file, key, meta, onProgress) {
  const prefix = random(8);
  const metaPlain = Buffer.from(JSON.stringify(meta), 'utf8');
  if (metaPlain.length > MAX_META) throw new SafeError('invalid', 'Metadata too large.');
  const fixed = Buffer.alloc(FIXED);
  MAGIC.copy(fixed); fixed.writeUInt32BE(CHUNK, 8); prefix.copy(fixed, 12); fixed.writeUInt32BE(metaPlain.length + TAG, 20);
  const h = await fs.promises.open(file, 'wx', 0o600);
  let ok = false; let total = 0;
  try {
    const put = async (b) => { let o = 0; while (o < b.length) o += (await h.write(b, o, b.length - o)).bytesWritten; };
    await put(Buffer.concat([fixed, seal(key, nonce(prefix, 0xffffffff), fixed, metaPlain)]));
    let index = 0; let current = null;
    const flush = async (last) => {
      if (index >= 0xffffffff) throw new SafeError('tooLarge', 'File too large.');
      await put(seal(key, nonce(prefix, index), blockAad(fixed, index, last), current));
      total += current.length; index += 1; onProgress?.(total);
    };
    for await (const b of blocks(source)) { if (current) await flush(false); current = b; }
    if (!current) current = Buffer.alloc(0);
    await flush(true);
    await h.sync(); // really on the disk before anyone deletes the original
    ok = true;
  } finally {
    await h.close();
    if (!ok) await fs.promises.rm(file, { force: true });
  }
  return total;
}

/** Random-access reader: videos, music and PDFs only read the blocks they need. */
export class SafeReader {
  static async open(file, key) {
    const r = new SafeReader();
    r.h = await fs.promises.open(file, 'r'); r.key = Buffer.from(key); r.cache = new Map();
    try {
      const fixed = await r.#raw(0, FIXED);
      if (!fixed.subarray(0, 8).equals(MAGIC)) throw new SafeError('invalid', 'Not a safe file.');
      r.fixed = fixed; r.chunk = fixed.readUInt32BE(8); r.prefix = fixed.subarray(12, 20);
      const metaLen = fixed.readUInt32BE(20);
      if (r.chunk < 1024 || r.chunk > (16 << 20) || metaLen < TAG || metaLen > MAX_META + TAG) throw new SafeError('invalid', 'Damaged safe file.');
      r.meta = JSON.parse(open(r.key, nonce(r.prefix, 0xffffffff), fixed, await r.#raw(FIXED, metaLen)).toString('utf8'));
      r.start = FIXED + metaLen;
      const rest = (await r.h.stat()).size - r.start; const full = r.chunk + TAG;
      if (rest < TAG) throw new SafeError('invalid', 'Damaged safe file.');
      r.count = Math.ceil(rest / full); r.lastLen = rest - (r.count - 1) * full;
      if (r.lastLen < TAG) throw new SafeError('invalid', 'Damaged safe file.');
      r.size = (r.count - 1) * r.chunk + r.lastLen - TAG;
      return r;
    } catch (e) { await r.close(); throw e; }
  }

  async #raw(position, length) {
    const b = Buffer.allocUnsafe(length); let n = 0;
    while (n < length) {
      const { bytesRead } = await this.h.read(b, n, length - n, position + n);
      if (!bytesRead) throw new SafeError('invalid', 'Damaged safe file.');
      n += bytesRead;
    }
    return b;
  }

  /** Decrypts and checks one block. The last few stay in memory until close(). */
  async block(i) {
    const hit = this.cache.get(i); if (hit) return hit;
    const last = i === this.count - 1;
    const ct = await this.#raw(this.start + i * (this.chunk + TAG), last ? this.lastLen : this.chunk + TAG);
    const plain = open(this.key, nonce(this.prefix, i), blockAad(this.fixed, i, last), ct);
    this.cache.set(i, plain);
    // dropped without wiping: a parallel read may still be copying from it. close() wipes the rest.
    if (this.cache.size > 4) this.cache.delete(this.cache.keys().next().value);
    return plain;
  }

  /** Copies of the bytes from..to (to excluded), block by block. */
  async* stream(from = 0, to = this.size) {
    let pos = from;
    while (pos < to) {
      const i = Math.floor(pos / this.chunk); const plain = await this.block(i); const o = pos - i * this.chunk;
      const n = Math.min(plain.length - o, to - pos);
      if (n <= 0) throw new SafeError('invalid', 'Damaged safe file.');
      yield Buffer.from(plain.subarray(o, o + n)); pos += n;
    }
  }

  async readAll(max = 2 ** 31 - 64) {
    if (this.size > max) throw new SafeError('tooLarge', 'File too large to load.');
    const out = Buffer.allocUnsafe(this.size); let n = 0;
    for await (const b of this.stream()) { b.copy(out, n); n += b.length; b.fill(0); }
    if (this.size === 0) await this.block(0); // even an empty file is authenticated
    return out;
  }

  async close() {
    if (this.cache) for (const b of this.cache.values()) b.fill(0);
    this.cache?.clear(); wipe(this.key);
    await this.h?.close().catch(() => {});
  }
}
