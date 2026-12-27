// keyring.json: one encrypted copy of the master key per unlock method (../FORMAT.md). Same file as Keyring.java.
//   pw        master password: Argon2id 64 MiB, 3 passes. Always there, works on any device.
//   pin, pat  PIN and pattern: Argon2id 32 MiB, 2 passes, then sealed with a key of this computer. 5 attempts.
//   bio       Windows Hello or Touch ID: the key comes from the computer's security chip (main/biometrics.mjs).
import fs from 'node:fs';
import { SafeError, random, wipe, b64, unb64, seal, open, writeAtomic } from './util.mjs';

export const SECRET_ATTEMPTS = 5;
export const MIN_PASSWORD = 10;
const PASSWORD_COST = { m: 65536, t: 3, p: 1 };
const SECRET_COST = { m: 32768, t: 2, p: 1 };

export class Keyring {
  /** kdf(secretBytes, salt, {m,t,p}) -> 32 bytes. binder: { seal, open } with a key of this computer, or null. */
  constructor(json, { kdf, binder = null }) { this.json = json; this.kdf = kdf; this.binder = binder; }

  static async create(password, tools) {
    checkPassword(password);
    const master = random(32);
    const k = new Keyring({ format: 'vault-safe-keyring', version: 1, safeId: random(16).toString('hex'), created: Date.now() }, tools);
    await k.setPassword(master, password);
    return { keyring: k, master };
  }
  static parse(text, tools) {
    let o; try { o = JSON.parse(text); } catch { throw new SafeError('invalid', 'Damaged keyring.'); }
    if (o?.format !== 'vault-safe-keyring' || o.version !== 1 || !o.pw || typeof o.pw !== 'object' || !/^[0-9a-f]{32}$/.test(o.safeId)) throw new SafeError('invalid', 'Not a Vault Safe keyring.');
    return new Keyring(o, tools);
  }
  static async load(file, tools) { return Keyring.parse(await fs.promises.readFile(file, 'utf8'), tools); }
  save(file) { return writeAtomic(file, JSON.stringify(this.json)); }

  get safeId() { return this.json.safeId; }
  has(method) { return Boolean(this.json[method]); }
  remove(method) { if (method !== 'pw') delete this.json[method]; }
  /** What a backup carries: nothing tied to this computer. */
  portable() {
    const o = structuredClone(this.json);
    for (const k of ['pin', 'pat', 'bio', 'fails', 'lockUntil', 'log', 'logSeen']) delete o[k];
    return new Keyring(o, { kdf: this.kdf });
  }

  async setPassword(master, password) {
    checkPassword(password);
    this.json.pw = await this.#wrap('pw', master, password.normalize('NFC'), PASSWORD_COST, null);
  }
  async openPassword(password) {
    try { const mk = await this.#unwrap('pw', String(password).normalize('NFC')); this.resetFails(); return mk; } catch (e) { if (e.code === 'auth') this.addFail('pw'); throw e; }
  }

  /** PIN (digits) or pattern (dots 0-8 in order). */
  async setSecret(method, master, secret) {
    checkSecret(method, secret);
    if (!this.binder) throw new SafeError('noDevice', 'No key of this computer.');
    const w = await this.#wrap(method, master, `${method}:${secret}`, SECRET_COST, this.binder);
    w.left = SECRET_ATTEMPTS; if (method === 'pin') w.length = secret.length;
    this.json[method] = w;
  }
  /** Wrong secret: one attempt less, at zero the method is deleted ('lockedOut'). The caller must save afterwards. */
  async openSecret(method, secret) {
    const w = this.json[method];
    if (!w || !['pin', 'pat'].includes(method)) throw new SafeError('lockedOut', 'Method not active.');
    try {
      const mk = await this.#unwrap(method, `${method}:${secret}`);
      w.left = SECRET_ATTEMPTS; this.resetFails(); return mk;
    } catch (e) {
      if (e.code !== 'auth') throw e;
      this.addFail(method);
      w.left = (Number.isInteger(w.left) ? Math.min(w.left, SECRET_ATTEMPTS) : SECRET_ATTEMPTS) - 1;
      if (w.left <= 0) { delete this.json[method]; throw new SafeError('lockedOut', 'Too many attempts.'); }
      throw e;
    }
  }
  attemptsLeft(method) { return this.json[method]?.left ?? 0; }

  /** Copy opened by a 32-byte key that the biometric check releases. info: public details needed to ask for it again. */
  setBio(master, kek, info) {
    const nonce = random(12);
    this.json.bio = { ...info, iv: b64(nonce), ct: b64(seal(kek, nonce, this.#aad('bio'), master)) };
  }
  openBio(kek) {
    const w = this.json.bio;
    const mk = open(kek, unb64(w?.iv, 64), this.#aad('bio'), unb64(w?.ct, 256));
    if (mk.length !== 32) throw new SafeError('invalid');
    this.resetFails(); return mk;
  }

  /** 5 wrong in a row, any method: wait 30 s, then 1, 2, 4... minutes, at most one hour. */
  get fails() { return this.json.fails || 0; }
  get lockUntil() { return this.json.lockUntil || 0; }
  addFail(method, now = Date.now()) {
    const fails = this.fails + 1; this.json.fails = fails;
    if (fails >= 5) this.json.lockUntil = now + Math.min(3600000, 30000 * 2 ** Math.min(fails - 5, 7));
    this.json.log = [...(this.json.log || []), { t: now, m: method }].slice(-50);
  }
  resetFails() { delete this.json.fails; delete this.json.lockUntil; }

  #aad(method) { return Buffer.from(`VSSAFE-WRAP-1:${method}:${this.safeId}`, 'utf8'); }
  async #wrap(method, master, secret, cost, binder) {
    const salt = random(16); const nonce = random(12); const pass = Buffer.from(secret, 'utf8');
    const kek = await this.kdf(pass, salt, cost); wipe(pass);
    try {
      const ct = seal(kek, nonce, this.#aad(method), master);
      const w = { kdf: 'argon2id', ...cost, salt: b64(salt) };
      if (binder) w.device = b64(await binder.seal(Buffer.concat([nonce, ct]))); else { w.nonce = b64(nonce); w.ct = b64(ct); }
      return w;
    } finally { wipe(kek); }
  }
  async #unwrap(method, secret) {
    const w = this.json[method]; const int = (v, a, b) => Number.isInteger(v) && v >= a && v <= b;
    if (!int(w.m, 8192, 262144) || !int(w.t, 1, 10) || !int(w.p, 1, 4)) throw new SafeError('invalid', 'Damaged keyring.');
    const salt = unb64(w.salt, 64); if (salt.length < 8) throw new SafeError('invalid', 'Damaged keyring.');
    let nonce; let ct;
    if (w.device) {
      let sealed;
      try { sealed = await this.binder.open(unb64(w.device, 2048)); } catch { throw new SafeError('noDevice', 'The key of this computer is not available.'); }
      if (sealed.length !== 60) throw new SafeError('invalid', 'Damaged keyring.');
      nonce = sealed.subarray(0, 12); ct = sealed.subarray(12);
    } else { nonce = unb64(w.nonce, 64); ct = unb64(w.ct, 256); }
    const pass = Buffer.from(secret, 'utf8');
    const kek = await this.kdf(pass, salt, { m: w.m, t: w.t, p: w.p }); wipe(pass);
    try {
      const mk = open(kek, nonce, this.#aad(method), ct);
      if (mk.length !== 32) throw new SafeError('invalid', 'Damaged keyring.');
      return mk;
    } finally { wipe(kek); }
  }
}

export function checkPassword(p) {
  if (typeof p !== 'string' || [...p.normalize('NFC')].length < MIN_PASSWORD) throw new SafeError('weakPassword', 'At least 10 characters.');
}
export function checkSecret(method, s) {
  const ok = typeof s === 'string' && (method === 'pin' ? /^[0-9]{4,12}$/.test(s) : method === 'pat' && /^[0-8]{4,9}$/.test(s) && new Set(s).size === s.length);
  if (!ok) throw new SafeError('input', 'Invalid PIN or pattern.');
}
