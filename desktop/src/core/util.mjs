// Small helpers shared by the core. Same results as VaultKdf.java in the Android app.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export class SafeError extends Error {
  constructor(code, message = code) { super(message); this.name = 'SafeError'; this.code = code; }
}
export const random = (n) => crypto.randomBytes(n);
export const wipe = (...list) => { for (const b of list) if (b && typeof b.fill === 'function') b.fill(0); };
export const b64 = (b) => Buffer.from(b).toString('base64');
export function unb64(text, max) {
  if (typeof text !== 'string') throw new SafeError('invalid', 'Missing field.');
  const t = text.replace(/\s/g, '');
  if (!/^[A-Za-z0-9+/]*={0,2}$/.test(t) || t.length % 4 !== 0) throw new SafeError('invalid', 'Invalid field.');
  const out = Buffer.from(t, 'base64');
  if (out.length > max) throw new SafeError('invalid', 'Field too large.');
  return out;
}

/** AES-256-GCM, 16-byte tag at the end (Web Crypto layout). */
export function seal(key, nonce, aad, data) {
  const c = crypto.createCipheriv('aes-256-gcm', key, nonce);
  if (aad) c.setAAD(aad);
  return Buffer.concat([c.update(data), c.final(), c.getAuthTag()]);
}
/** Throws SafeError('auth') when the key is wrong or a byte was changed. */
export function open(key, nonce, aad, data) {
  if (nonce.length !== 12) throw new SafeError('invalid', 'Invalid nonce.');
  if (data.length < 16) throw new SafeError('auth', 'Too short.');
  const d = crypto.createDecipheriv('aes-256-gcm', key, nonce, { authTagLength: 16 });
  if (aad) d.setAAD(aad);
  d.setAuthTag(data.subarray(data.length - 16));
  const plain = d.update(data.subarray(0, data.length - 16));
  try { d.final(); } catch { plain.fill(0); throw new SafeError('auth', 'Wrong key or damaged data.'); }
  return plain;
}
export const hkdf = (ikm, salt, info) => Buffer.from(crypto.hkdfSync('sha256', ikm, salt, Buffer.from(info, 'ascii'), 32));

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
/** Rename that survives an antivirus holding the file for a moment (Windows). */
export async function rename(from, to) {
  for (let i = 0; ; i += 1) {
    try { await fs.promises.rename(from, to); return; } catch (e) {
      if (i >= 20 || !['EPERM', 'EACCES', 'EBUSY'].includes(e.code)) throw e;
      await sleep(50);
    }
  }
}
/** Never leaves a half-written file in place of the previous one. */
export async function writeAtomic(file, data) {
  const tmp = `${file}.${random(4).toString('hex')}.tmp`;
  const h = await fs.promises.open(tmp, 'wx', 0o600);
  try {
    try { await h.writeFile(data); await h.sync(); } finally { await h.close(); }
    await rename(tmp, file);
  } catch (e) { await fs.promises.rm(tmp, { force: true }); throw e; }
}
/** "name.txt", then "name (1).txt"... */
export function freePath(file) {
  const taken = (p) => { try { fs.lstatSync(p); return true; } catch { return false; } };
  if (!taken(file)) return file;
  const { dir, name, ext } = path.parse(file);
  for (let i = 1; ; i += 1) { const c = path.join(dir, `${name} (${i})${ext}`); if (!taken(c)) return c; }
}
/** One job at a time, in order. */
export function mutex() {
  let tail = Promise.resolve();
  return (job) => { const run = tail.then(job, job); tail = run.catch(() => {}); return run; };
}
