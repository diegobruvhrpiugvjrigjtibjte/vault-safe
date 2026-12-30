// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
// Vault Semplice: common engine of every .vault format (format 4, reads 1-3 too).
//
// ONE implementation, used by the website (bundled into vendor/pq-crypto-v14.js and run inside the
// Web Worker), by the CLI (bundled to CommonJS) and by the macOS/Linux desktop app. The Windows app
// (C#) and the Android app (Java) implement the same bytes; FORMAT-3.md and FORMAT-4.md describe them and
// tests/format3.test.mjs and tests/format4.test.mjs plus the interop matrix check that every platform opens every file.
//
// It only uses Web Crypto, @noble/post-quantum, @noble/curves and hash-wasm, so it runs unchanged in
// browsers, Web Workers and Node.js 20.19+.
//
// What it reads (all of them, on every platform):
//   password vaults   secure-vault-web v1/v2 (PBKDF2, iterations honoured), vault-semplice-text,
//                     vault-semplice v3 (Argon2id), VSVLT4PW (format 4, sealed)
//   post-quantum      VSVLT2PQ (ML-KEM-768, with and without authenticated header),
//                     VSVLT3PQ (hybrid ML-KEM-1024 + X25519), VSVLT4PQ (format 4, sealed)
//   Core Lock         VSCORELK1 (plain recovery document), VSCORELK2 (password-protected document),
//                     VSCORELK3 (format 4, sealed, opaque recovery document)
//   keys              public key v1 (ML-KEM-768) and v2 (hybrid), private key v1/v2/v3
// What it writes by default (format 4): VSVLT4PW, VSVLT4PQ (VSVLT2PQ only when the recipient still
// has an old ML-KEM-768 key), VSCORELK3, hybrid key pairs. Format 4 files show no metadata at all:
// name, type, size, dates, limits, owner and ids are inside the encryption.

import { ml_kem768, ml_kem1024 } from '@noble/post-quantum/ml-kem.js';
import { x25519 } from '@noble/curves/ed25519.js';
import { argon2id } from 'hash-wasm';

export const ENGINE_VERSION = '4.0.0';

const te = new TextEncoder();
const td = new TextDecoder('utf-8', { fatal: true });
const wc = () => globalThis.crypto;
const subtle = () => globalThis.crypto.subtle;

export const MAX_FILE = 1024 * 1024 * 1024;
export const MIN_NEW_PASSWORD = 10;
const MAX_JSON = 2 * MAX_FILE;
const MAX_KEY_TEXT = 64 * 1024;
const MAX_RECAP_TEXT = 16 * 1024 * 1024;
const MAX_RECAP_BINARY = 8 * 1024 * 1024;
const MAX_HEADER = 64 * 1024;

// ------------------------------------------------------------------------------------------------ errors

export class VaultError extends Error {
  constructor(code, message) { super(message); this.name = 'VaultError'; this.code = code; }
}
const fail = (code, message) => { throw new VaultError(code, message); };
const UNLOCK = 'Unable to unlock key or file';

// ------------------------------------------------------------------------------------------------ bytes

export function b64(bytes) {
  const u = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  let s = '';
  for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode.apply(null, u.subarray(i, i + 0x8000));
  return btoa(s);
}

export function unb64(text, max = MAX_FILE + 64) {
  if (typeof text !== 'string' || text.length > 2 * max + 4096) fail('invalid', 'Invalid data');
  const clean = text.replace(/\s+/g, '');
  if (clean.length > Math.ceil(max * 4 / 3) + 8 || !/^[A-Za-z0-9+/]*={0,2}$/.test(clean)) fail('invalid', 'Invalid data');
  let bin;
  try { bin = atob(clean); } catch { fail('invalid', 'Invalid data'); } // truncated text: not a multiple of 4
  if (bin.length > max) fail('invalid', 'Invalid data');
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i += 1) out[i] = bin.charCodeAt(i);
  return out;
}

export function random(n) {
  const out = new Uint8Array(n);
  for (let i = 0; i < n; i += 65536) wc().getRandomValues(out.subarray(i, Math.min(n, i + 65536)));
  return out;
}

/** Uniform integer in [0, n) from the system CSPRNG (no Math.random anywhere in the engine). */
export function randomInt(n) {
  if (!Number.isSafeInteger(n) || n < 1 || n > 0x100000000) throw new RangeError('randomInt');
  const limit = Math.floor(0x100000000 / n) * n;
  const buf = new Uint32Array(1);
  for (;;) { wc().getRandomValues(buf); if (buf[0] < limit) return buf[0] % n; }
}

export const wipe = (...arrays) => { for (const a of arrays) if (a && typeof a.fill === 'function') a.fill(0); };
const concat = (...parts) => {
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0; for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
};
const equalBytes = (a, b) => {
  if (!a || !b || a.length !== b.length) return false;
  let d = 0; for (let i = 0; i < a.length; i += 1) d |= a[i] ^ b[i];
  return d === 0;
};
const startsWith = (bytes, ascii) => bytes.length >= ascii.length && [...ascii].every((c, i) => bytes[i] === c.charCodeAt(0));
const sha256 = async (u) => new Uint8Array(await subtle().digest('SHA-256', u));
const uuid = () => (typeof wc().randomUUID === 'function' ? wc().randomUUID() : [...random(16)].map((b) => b.toString(16).padStart(2, '0')).join(''));
const toBytes = (x) => {
  if (x instanceof Uint8Array) return x;
  if (x instanceof ArrayBuffer) return new Uint8Array(x);
  fail('invalid', 'Expected byte array or ArrayBuffer');
};

function parseJson(textOrBytes, limit = MAX_JSON) {
  const size = typeof textOrBytes === 'string' ? textOrBytes.length : toBytes(textOrBytes).length;
  if (size > limit) fail('tooLarge', 'Input too large');
  let text = typeof textOrBytes === 'string' ? textOrBytes : td.decode(toBytes(textOrBytes));
  if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
  return JSON.parse(text);
}

// ------------------------------------------------------------------------------------------------ AES-GCM

const aesKey = (raw, usages = ['encrypt', 'decrypt']) => subtle().importKey('raw', raw, 'AES-GCM', false, usages);
async function gcmEncrypt(key, iv, data, aad) {
  const params = { name: 'AES-GCM', iv };
  if (aad) params.additionalData = aad;
  return new Uint8Array(await subtle().encrypt(params, key, data));
}
async function gcmDecrypt(key, iv, data, aad) {
  const params = { name: 'AES-GCM', iv };
  if (aad) params.additionalData = aad;
  return new Uint8Array(await subtle().decrypt(params, key, data));
}

// ------------------------------------------------------------------------------------------------ passwords and KDFs

/** Format 3 always hashes the NFC form of the password, so macOS (NFD input) and Windows agree. */
export const normalizePassword = (password) => String(password ?? '').normalize('NFC');
function newPassword(password, normalize = true) {
  if (typeof password !== 'string' || password.normalize('NFC').length < MIN_NEW_PASSWORD)
    fail('weakPassword', 'New password must be at least 10 characters');
  // V1/V2 compatibility APIs still hash the raw form; never change old bytes.
  return normalize ? password.normalize('NFC') : password;
}

/** Forms tried when opening files written before format 3, which hashed the raw input. */
function legacyPasswordCandidates(password) {
  const raw = String(password ?? '');
  return [...new Set([raw, raw.normalize('NFC'), raw.normalize('NFD')])];
}
/** Forms tried for key files and Core Lock documents (same tolerance the site always had). */
// Newer key formats explicitly hash NFC. Preserve the historical outer-space
// tolerance without rerunning the KDF for duplicate canonical forms.
function normalizedPasswordCandidates(password) {
  const pw = normalizePassword(password);
  return [...new Set([pw, pw.trim().normalize('NFC')])];
}
function tolerantPasswordCandidates(password) {
  const raw = String(password ?? '');
  return [...new Set([raw.normalize('NFC'), raw, raw.normalize('NFD'), raw.trim().normalize('NFC'), raw.trim(), raw.trim().normalize('NFD')])];
}

export const DEFAULT_PBKDF2_ITERATIONS = 250000;
export const MAX_PBKDF2_ITERATIONS = 10000000;

async function pbkdf2Key(password, salt, keyLength, iterations) {
  if (![128, 192, 256].includes(keyLength)) fail('unsupported', 'Unsupported key length');
  if (!Number.isSafeInteger(iterations) || iterations < 1 || iterations > MAX_PBKDF2_ITERATIONS) fail('invalid', 'Invalid iteration count');
  const pass = te.encode(password);
  try {
    const base = await subtle().importKey('raw', pass, 'PBKDF2', false, ['deriveKey']);
    return await subtle().deriveKey({ name: 'PBKDF2', salt, iterations, hash: 'SHA-256' }, base, { name: 'AES-GCM', length: keyLength }, false, ['encrypt', 'decrypt']);
  } finally { wipe(pass); }
}

/** Argon2id cost presets. Memory stays at 64 MiB on every level so phones can always open the file. */
export const SECURITY_LEVELS = Object.freeze({
  standard: Object.freeze({ memorySize: 65536, iterations: 3, parallelism: 1 }),
  alta: Object.freeze({ memorySize: 65536, iterations: 6, parallelism: 1 }),
  massima: Object.freeze({ memorySize: 65536, iterations: 10, parallelism: 1 }),
});
export const DEFAULT_LEVEL = 'standard';
export const normalizeLevel = (level) => {
  if (level === undefined || level === null) return DEFAULT_LEVEL;
  const key = String(level).trim().toLowerCase();
  const aliases = { high: 'alta', maximum: 'massima', max: 'massima' };
  const alias = Object.hasOwn(aliases, key) ? aliases[key] : key;
  if (!Object.hasOwn(SECURITY_LEVELS, alias)) fail('invalid', 'Unknown security level');
  return alias;
};

function creationLevel(options) {
  const level = normalizeLevel(options.securityLevel ?? options.level);
  if (options.securityLevel != null && options.level != null && level !== normalizeLevel(options.level))
    fail('invalid', 'Conflicting security levels');
  return level;
}

function checkArgon2(p) {
  if (!p || typeof p !== 'object') fail('invalid', 'Invalid key derivation parameters');
  const { memorySize, iterations, parallelism } = p;
  const ok = Number.isSafeInteger(memorySize) && memorySize >= 8192 && memorySize <= 262144
    && Number.isSafeInteger(iterations) && iterations >= 1 && iterations <= 10
    && Number.isSafeInteger(parallelism) && parallelism >= 1 && parallelism <= 4
    && (p.hashLength === undefined || p.hashLength === 32);
  if (!ok) fail('invalid', 'Invalid key derivation parameters');
  return { memorySize, iterations, parallelism };
}

async function argon2Raw(passwordBytes, salt, p) {
  const q = checkArgon2(p);
  return argon2id({ password: passwordBytes, salt, parallelism: q.parallelism, iterations: q.iterations, memorySize: q.memorySize, hashLength: 32, outputType: 'binary' });
}
async function argon2AesKey(password, salt, p) {
  const pass = te.encode(password);
  let raw;
  try { raw = await argon2Raw(pass, salt, p); return await aesKey(raw); } finally { wipe(pass, raw); }
}

// ------------------------------------------------------------------------------------------------ password vaults

export const PASSWORD_FORMAT_V2 = 'secure-vault-web';
export const PASSWORD_FORMAT_V3 = 'vault-semplice';
export const LEGACY_TEXT_FORMAT = 'vault-semplice-text';

// Version 2 authenticated header: names and order are part of the format (see FORMAT.md).
export const V2_AAD_FIELDS = Object.freeze([
  'version', 'format', 'algorithm', 'keyLength', 'requestedKeyLength',
  'iterations', 'securityLevel', 'id', 'fileName', 'mimeType', 'size',
  'createdAt', 'expiresAt', 'maxOpens', 'ownerUid', 'salt', 'iv',
]);
export function buildV2Aad(vault) {
  const header = {};
  for (const field of V2_AAD_FIELDS) header[field] = vault[field];
  return te.encode(JSON.stringify(header));
}

function checkedCount(value) {
  if (value === undefined || value === null) return 0;
  if (typeof value !== 'number' && !(typeof value === 'string' && /^\d+$/.test(value)))
    fail('invalid', 'Invalid opening count');
  const n = Number(value);
  if (!Number.isSafeInteger(n) || n < 0) fail('invalid', 'Invalid opening count');
  return n;
}
function checkOpenLimits(meta, usedOpens = 0, now = new Date()) {
  if (!(now instanceof Date || typeof now === 'number') || !Number.isFinite(Number(now))) fail('invalid', 'Invalid current time');
  if (meta.expiresAt) {
    const expiresAt = new Date(meta.expiresAt);
    if (Number.isNaN(expiresAt.getTime())) fail('expiry', 'Invalid expiry date');
    if (expiresAt <= now) fail('expired', 'This vault has expired');
  }
  const maxOpens = checkedCount(meta.maxOpens);
  const used = Math.max(checkedCount(usedOpens), checkedCount(meta.openCount));
  if (maxOpens > 0 && used >= maxOpens) fail('maxOpens', 'This vault has no openings left');
}

function normalizeExpiry(value) {
  if (!value) return null;
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) fail('expiry', 'Invalid expiry date');
  return d.toISOString();
}

// ------------------------------------------------------------------------------------------------ format 4: sealed files
//
// Since engine 4.0.0 nothing about the file is readable without the secret: no JSON, no name, type,
// size, dates, limits, owner, vault id or recipient key id. Outside the encryption there is only a fixed
// magic and the public cryptographic parameters (Argon2id cost, salt, nonces, KEM capsule). Inside, the
// plaintext is a "sealed payload":
//
//   uint32 BE metaLength | metadata JSON (UTF-8) | file bytes | zero padding
//
// The padding takes the payload to padme(length) (Nikitin et al., PURBs, 2019): at most about +12%,
// so the exact size of the file is not readable either. See FORMAT-4.md.

const PW4_MAGIC = 'VSVLT4PW';
const PQ4_MAGIC = 'VSVLT4PQ';
const CL3_MAGIC = 'VSCORELK3';
const RECAP3_MAGIC = 'VSRECAP3';
export const RECAP3_BEGIN = '-----BEGIN VAULT SEMPLICE RECOVERY-----';
export const RECAP3_END = '-----END VAULT SEMPLICE RECOVERY-----';
const HKDF_INFO_V4 = te.encode('Vault Semplice v4 ML-KEM-1024+X25519 wrapping key');
const HKDF_INFO_CL3 = te.encode('Vault Semplice Core Lock 3 layer');
const PW4_HEAD = 42;                       // magic 8 | memory KiB u32 | iterations u8 | parallelism u8 | salt 16 | nonce 12
const KEM4 = 1568;                         // ML-KEM-1024 ciphertext
const HYB_AAD = KEM4 + 32 + 32;            // capsule | ephemeral X25519 key | HKDF salt (bound as associated data)
const HYB_HEAD = HYB_AAD + 12 + 48 + 12;   // ... | wrap nonce | wrapped file key | file nonce
const RECAP3_HEAD = 58;                    // magic 8 | container id 16 | memory u32 | iterations u8 | parallelism u8 | salt 16 | nonce 12
const MAX_META = 16 * 1024;
const MAGIC4 = [PW4_MAGIC, PQ4_MAGIC, CL3_MAGIC];

const bitLength = (n) => { let b = 0; while (n >= 1) { n = Math.floor(n / 2); b += 1; } return b; };
/** Padmé: rounds a length up so that only about log log bits of it remain visible. */
export function padme(length) {
  if (!Number.isSafeInteger(length) || length < 0) throw new RangeError('padme');
  if (length < 2) return length;
  const e = bitLength(length) - 1;
  const lastBits = e - bitLength(e);
  if (lastBits <= 0) return length;
  const step = 2 ** lastBits;
  const padded = Math.ceil(length / step) * step;
  if (!Number.isSafeInteger(padded)) throw new RangeError('padme');
  return padded;
}

// Derived upper bound: maximum padded payload + master tag + worst-case
// Core Lock 3 layers and header. It is an input check, not a RAM guarantee.
export const MAX_SEALED_PAYLOAD = padme(4 + MAX_META + MAX_FILE);
export const MAX_SEALED_CONTAINER = MAX_SEALED_PAYLOAD + 25 + 16 + 1000 * (HYB_HEAD + 16);
function checkMetadata(meta) {
  if (!meta || typeof meta !== 'object' || Array.isArray(meta) || !Number.isSafeInteger(meta.size) || meta.size < 0 || meta.size > MAX_FILE)
    fail('invalid', 'Invalid vault metadata');
  for (const name of ['fileName', 'mimeType', 'createdAt'])
    if (meta[name] !== undefined && typeof meta[name] !== 'string') fail('invalid', 'Invalid vault metadata');
}
function sealPayload(meta, bytes) {
  checkMetadata(meta);
  if (meta.size !== bytes.length) fail('invalid', 'Invalid vault metadata');
  const m = te.encode(JSON.stringify(meta));
  if (m.length > MAX_META) fail('invalid', 'Metadata too large');
  const used = 4 + m.length + bytes.length;
  const out = new Uint8Array(padme(used));
  new DataView(out.buffer).setUint32(0, m.length, false);
  out.set(m, 4);
  out.set(bytes, 4 + m.length);
  return out;
}

function unsealPayload(plain) {
  if (plain.length < 4) fail('invalid', 'Invalid vault');
  const n = new DataView(plain.buffer, plain.byteOffset, plain.byteLength).getUint32(0, false);
  if (n < 2 || n > MAX_META || 4 + n > plain.length) fail('invalid', 'Invalid vault');
  let meta;
  try { meta = JSON.parse(td.decode(plain.subarray(4, 4 + n))); } catch { fail('invalid', 'Invalid vault'); }
  checkMetadata(meta);
  const end = 4 + n + meta.size;
  if (end > plain.length || padme(end) !== plain.length) fail('invalid', 'Invalid vault');
  for (let i = end; i < plain.length; i += 1) if (plain[i] !== 0) fail('invalid', 'Invalid vault');
  return { meta, bytes: plain.slice(4 + n, end) };
}

const u32 = (n) => { const b = new Uint8Array(4); new DataView(b.buffer).setUint32(0, n, false); return b; };
const readU32 = (u, o) => new DataView(u.buffer, u.byteOffset, u.byteLength).getUint32(o, false);

/** True for a format 4 file (or a Core Lock 3 container). */
export const isSealedVault = (bytes) => { const u = toBytes(bytes); return MAGIC4.some((m) => u.length >= m.length && startsWith(u, m)); };

/**
 * Text armor: a format 4 file written as plain base64 (the website's text tool puts it in a PDF, and
 * a vault pasted from an e-mail arrives like that). Returns the binary file, or null when it is not one.
 */
export function dearmor(input) {
  let s;
  if (typeof input === 'string') s = input;
  else {
    const u = toBytes(input);
    if (u.length > 2 * MAX_FILE) return null;
    // only text that starts like base64 of a format 4 magic ("VlNWTFQ0" or "VlNDT1JF") is worth decoding
    const lead = String.fromCharCode(...u.subarray(0, Math.min(64, u.length))).replace(/^﻿|^\xEF\xBB\xBF/, '').trimStart();
    if (!/^(VlNWTFQ0|VlNDT1JFTEsz)/.test(lead)) return null;
    try { s = td.decode(u); } catch { return null; }
  }
  if (s.length > 2 * MAX_SEALED_CONTAINER) return null;
  const clean = s.replace(/^﻿/, '').replace(/\s+/g, '');
  if (!/^(VlNWTFQ0|VlNDT1JFTEsz)/.test(clean) || !/^[A-Za-z0-9+/]*={0,2}$/.test(clean)) return null;
  let out;
  try { out = unb64(clean, MAX_SEALED_CONTAINER); } catch { return null; }
  return isSealedVault(out) ? out : null;
}

/** The bytes of a vault given as bytes, ArrayBuffer or text (JSON vaults stay as they are, armored ones are decoded). */
function vaultBytes(input) {
  if (typeof input === 'string') {
    if (input.length > MAX_JSON) fail('tooLarge', 'Input too large');
    return dearmor(input) || te.encode(input);
  }
  const u = toBytes(input);
  if (isSealedVault(u)) return u;
  return dearmor(u) || u;
}

// ---- password vault, format 4

function passwordMeta(bytes, file, options, securityLevel) {
  return {
    fileName: String(file?.name ?? file?.fileName ?? 'file'),
    mimeType: String(file?.type || file?.mimeType || 'application/octet-stream'),
    size: bytes.length,
    createdAt: new Date().toISOString(),
    expiresAt: normalizeExpiry(options.expiresAt),
    maxOpens: checkedCount(options.maxOpens),
    ownerUid: options.ownerUid ?? null,
    id: options.id === undefined || options.id === null ? uuid() : String(options.id),
    securityLevel,
  };
}

/**
 * Creates a format 4 password vault and also returns its metadata (which is only inside the file).
 * @returns {Promise<{vault: Uint8Array, meta: object}>}
 */
export async function encryptPasswordVaultWithMeta(bytes, file, password, options = {}) {
  bytes = toBytes(bytes);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  const pw = newPassword(password);
  const securityLevel = creationLevel(options);
  const p = SECURITY_LEVELS[securityLevel];
  const meta = passwordMeta(bytes, file, options, securityLevel);
  if (!meta.id || meta.id.length > 1024) fail('invalid', 'Invalid vault identifier');
  const head = new Uint8Array(PW4_HEAD);
  head.set(te.encode(PW4_MAGIC), 0);
  head.set(u32(p.memorySize), 8);
  head[12] = p.iterations;
  head[13] = p.parallelism;
  const salt = random(16); const iv = random(12);
  head.set(salt, 14); head.set(iv, 30);
  const key = await argon2AesKey(pw, salt, p);
  const plain = sealPayload(meta, bytes);
  try {
    const ciphertext = await gcmEncrypt(key, iv, plain, head);
    return { vault: concat(head, ciphertext), meta };
  } finally { wipe(plain); }
}

/**
 * Creates a password vault (format 4: Argon2id + AES-256-GCM, everything sealed).
 * @returns {Promise<Uint8Array>} the bytes of the .vault file
 */
export async function encryptPasswordVault(bytes, file, password, options = {}) {
  return (await encryptPasswordVaultWithMeta(bytes, file, password, options)).vault;
}

function readPasswordV4(u) {
  if (u.length < PW4_HEAD + 16 + 4 || u.length > PW4_HEAD + 16 + MAX_SEALED_PAYLOAD || !startsWith(u, PW4_MAGIC)) fail('invalid', 'Invalid vault');
  const argon2 = checkArgon2({ memorySize: readU32(u, 8), iterations: u[12], parallelism: u[13] });
  return { argon2, head: u.subarray(0, PW4_HEAD), salt: u.subarray(14, 30), iv: u.subarray(30, 42), ciphertext: u.subarray(PW4_HEAD) };
}

async function decryptPasswordV4(u, password, options) {
  const v = readPasswordV4(u);
  const key = await argon2AesKey(normalizePassword(password), v.salt, v.argon2);
  let plain;
  try { plain = await gcmDecrypt(key, v.iv, v.ciphertext, v.head); } catch { fail('auth', 'Wrong password or modified file'); }
  try {
    const { meta, bytes } = unsealPayload(plain);
    try {
      if (typeof meta.id !== 'string' || !meta.id || meta.id.length > 1024) fail('invalid', 'Invalid vault identifier');
      const map = options.usedOpensById;
      const byId = map && typeof map === 'object' && Object.hasOwn(map, meta.id) ? checkedCount(map[meta.id]) : 0;
      checkOpenLimits(meta, Math.max(checkedCount(options.usedOpens), byId), options.now);
    } catch (error) { wipe(bytes); throw error; }
    return { bytes, meta: { ...meta, openCount: 0 }, version: 4, kind: 'password' };
  } finally { wipe(plain); }
}

// ---- hybrid ML-KEM-1024 + X25519 seal, shared by post-quantum vaults (format 4) and Core Lock 3 layers

/**
 * Encrypts plain for a hybrid recipient. "lead" is bound as associated data together with the capsule,
 * the ephemeral key and the HKDF salt; it is written in front only when writeLead is true.
 */
async function hybridSeal(plain, recipient, lead, info, writeLead) {
  if (recipient.algorithm !== ALG_HYBRID) fail('badPublicKey', 'Invalid public key');
  const fileKey = random(32); const fileNonce = random(12); const wrapNonce = random(12); const hkdfSalt = random(32);
  let kemSecret; let ecdhSecret; let ephemeral; let ikm;
  try {
    const kem = ml_kem1024.encapsulate(recipient.publicKey); kemSecret = kem.sharedSecret;
    ephemeral = x25519.utils.randomSecretKey();
    const ephemeralPublic = x25519.getPublicKey(ephemeral);
    ecdhSecret = x25519.getSharedSecret(ephemeral, recipient.x25519PublicKey);
    if (ecdhSecret.every((b) => b === 0)) fail('badPublicKey', 'Invalid public key');
    const aad = concat(lead, kem.cipherText, ephemeralPublic, hkdfSalt);
    ikm = hybridIkm(kemSecret, ecdhSecret, ephemeralPublic, recipient.x25519PublicKey, kem.cipherText);
    const wrappedKey = await gcmEncrypt(await hkdfAesKey(ikm, hkdfSalt, info, 'SHA-512'), wrapNonce, fileKey, aad);
    const ciphertext = await gcmEncrypt(await aesKey(fileKey), fileNonce, plain, aad);
    return concat(writeLead ? lead : new Uint8Array(0), kem.cipherText, ephemeralPublic, hkdfSalt, wrapNonce, wrappedKey, fileNonce, ciphertext);
  } finally { wipe(fileKey, kemSecret, ecdhSecret, ephemeral, ikm); }
}

/** Opens hybridSeal output starting at offset. A key that is not the recipient's fails with keyMismatch. */
async function hybridOpen(u, offset, lead, key, info) {
  if (key.algorithm !== ALG_HYBRID) fail('keyMismatch', 'This private key is not the one the vault was made for');
  if (u.length < offset + HYB_HEAD + 16) fail('invalid', 'Invalid vault');
  const kemCiphertext = u.subarray(offset, offset + KEM4);
  const ephemeralPublic = u.subarray(offset + KEM4, offset + KEM4 + 32);
  const hkdfSalt = u.subarray(offset + KEM4 + 32, offset + HYB_AAD);
  const wrapNonce = u.subarray(offset + HYB_AAD, offset + HYB_AAD + 12);
  const wrappedKey = u.subarray(offset + HYB_AAD + 12, offset + HYB_AAD + 60);
  const fileNonce = u.subarray(offset + HYB_AAD + 60, offset + HYB_HEAD);
  const ciphertext = u.subarray(offset + HYB_HEAD);
  const aad = concat(lead, u.subarray(offset, offset + HYB_AAD));
  let kemSecret; let ecdhSecret; let ikm; let fileKey;
  try {
    kemSecret = ml_kem1024.decapsulate(kemCiphertext, key.secretKey);
    ecdhSecret = x25519.getSharedSecret(key.x25519SecretKey, ephemeralPublic);
    const x25519PublicKey = key.x25519PublicKey || x25519.getPublicKey(key.x25519SecretKey);
    ikm = hybridIkm(kemSecret, ecdhSecret, ephemeralPublic, x25519PublicKey, kemCiphertext);
    try { fileKey = await gcmDecrypt(await hkdfAesKey(ikm, hkdfSalt, info, 'SHA-512'), wrapNonce, wrappedKey, aad); }
    catch { fail('keyMismatch', 'This private key is not the one the vault was made for'); }
    try { return await gcmDecrypt(await aesKey(fileKey), fileNonce, ciphertext, aad); }
    catch { fail('unlock', UNLOCK); }
  } finally { wipe(kemSecret, ecdhSecret, ikm, fileKey); }
}

// ---- password vault, format 3 (still opened everywhere; written only for tests and sample files)

/**
 * Creates a format 3 password vault (Argon2id + AES-256-GCM, header bound as associated data).
 * Its metadata is readable without the password: new files use encryptPasswordVault (format 4).
 * @returns {Promise<string>} the text of the .vault file
 */
export async function encryptPasswordVaultV3(bytes, file, password, options = {}) {
  bytes = toBytes(bytes);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  const pw = newPassword(password);
  const securityLevel = creationLevel(options);
  const argon2 = { ...SECURITY_LEVELS[securityLevel] };
  const salt = random(16);
  const iv = random(12);
  const header = {
    format: PASSWORD_FORMAT_V3,
    version: 3,
    algorithm: 'AES-256-GCM',
    kdf: 'Argon2id',
    argon2,
    securityLevel,
    id: options.id === undefined || options.id === null ? uuid() : String(options.id),
    fileName: String(file?.name ?? file?.fileName ?? 'file'),
    mimeType: String(file?.type || file?.mimeType || 'application/octet-stream'),
    size: bytes.length,
    createdAt: new Date().toISOString(),
    expiresAt: normalizeExpiry(options.expiresAt),
    maxOpens: checkedCount(options.maxOpens),
    ownerUid: options.ownerUid ?? null,
    salt: b64(salt),
    iv: b64(iv),
  };
  const headerText = JSON.stringify(header);
  const key = await argon2AesKey(pw, salt, argon2);
  const ciphertext = await gcmEncrypt(key, iv, bytes, te.encode(headerText));
  return JSON.stringify({ format: PASSWORD_FORMAT_V3, version: 3, header: headerText, openCount: 0, ciphertext: b64(ciphertext) });
}

/**
 * Creates a version 2 password vault, readable by apps older than format 3.
 * Only used for compatibility tests and the explicit "old apps" option.
 */
export async function encryptPasswordVaultV2(bytes, file, password, options = {}) {
  bytes = toBytes(bytes);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  const pw = newPassword(password, false);
  const keyLength = options.keyLength ?? 256;
  const salt = random(16);
  const iv = random(12);
  const iterations = options.iterations;
  if (iterations !== undefined && (!Number.isSafeInteger(iterations) || iterations < DEFAULT_PBKDF2_ITERATIONS || iterations > MAX_PBKDF2_ITERATIONS))
    fail('invalid', 'Invalid iteration count for new vault');
  const maxOpens = checkedCount(options.maxOpens);
  const key = await pbkdf2Key(pw, salt, keyLength, iterations ?? DEFAULT_PBKDF2_ITERATIONS);
  const vault = {
    version: 2, format: PASSWORD_FORMAT_V2, algorithm: 'AES-GCM', keyLength, requestedKeyLength: keyLength,
    iterations, securityLevel: options.securityLevel,
    id: options.id === undefined || options.id === null ? uuid() : String(options.id), fileName: String(file?.name ?? 'file'), mimeType: String(file?.type || 'application/octet-stream'),
    size: bytes.length, createdAt: new Date().toISOString(), expiresAt: normalizeExpiry(options.expiresAt),
    maxOpens, openCount: 0, ownerUid: options.ownerUid ?? null, salt: b64(salt), iv: b64(iv),
  };
  vault.ciphertext = b64(await gcmEncrypt(key, iv, bytes, buildV2Aad(vault)));
  return JSON.stringify(vault);
}

/** Reads the outer JSON of a password vault and returns its kind and a flat metadata view, without the password. */
export function inspectPasswordVault(textOrBytes) {
  const sealed = typeof textOrBytes === 'string' ? dearmor(textOrBytes) : (isSealedVault(textOrBytes) ? toBytes(textOrBytes) : dearmor(textOrBytes));
  if (sealed) {
    if (!startsWith(sealed, PW4_MAGIC)) fail('unsupported', 'Not a password vault');
    const v = readPasswordV4(sealed);
    // format 4: the metadata is inside the encryption, only the cost of the key derivation is public
    return { kind: 'password', version: 4, sealed: true, vault: null, header: null, meta: null, argon2: v.argon2 };
  }
  let vault;
  try { vault = parseJson(textOrBytes); } catch { fail('invalid', 'Not a .vault file'); }
  if (!vault || typeof vault !== 'object' || Array.isArray(vault)) fail('invalid', 'Not a .vault file');
  if (vault.format === PASSWORD_FORMAT_V3) {
    if (vault.version !== 3 || typeof vault.header !== 'string' || vault.header.length > MAX_HEADER) fail('unsupported', 'Unsupported vault version');
    let header;
    try { header = JSON.parse(vault.header); } catch { fail('invalid', 'Invalid vault header'); }
    if (header?.format !== PASSWORD_FORMAT_V3 || header.version !== 3 || header.kdf !== 'Argon2id' || header.algorithm !== 'AES-256-GCM') fail('unsupported', 'Unsupported vault version');
    return { kind: 'password', version: 3, vault, header, meta: { ...header, openCount: vault.openCount ?? 0 } };
  }
  if (vault.format === PASSWORD_FORMAT_V2) {
    if (![1, 2].includes(Number(vault.version))) fail('unsupported', 'Unsupported vault version');
    const { ciphertext: _c, ...meta } = vault;
    return { kind: 'password', version: Number(vault.version) >= 2 ? 2 : 1, vault, header: null, meta };
  }
  if (vault.format === LEGACY_TEXT_FORMAT) {
    const { ciphertext: _c, ...meta } = vault;
    return { kind: 'legacy-text', version: 1, vault, header: null, meta: { ...meta, mimeType: 'text/plain' } };
  }
  fail('unsupported', 'Unsupported vault format');
}

/**
 * Opens any password vault (v1, v2, v3, old text vaults).
 * @param {{usedOpens?: number, usedOpensById?: Object<string, number>, now?: Date}} [options] usedOpens = opens
 *   already counted on this device; usedOpensById = the same per vault id, for format 4 where the id is only
 *   known after decryption. Expiry and open limits are checked before the content is returned.
 * @returns {Promise<{bytes: Uint8Array, meta: object, version: number, kind: string}>}
 */
export async function decryptPasswordVault(textOrBytes, password, options = {}) {
  const info = inspectPasswordVault(textOrBytes);
  if (info.version === 4) return decryptPasswordV4(vaultBytes(textOrBytes), password, options);
  const { vault, meta } = info;

  if (info.version === 3) {
    const h = info.header;
    const salt = unb64(h.salt, 64);
    const iv = unb64(h.iv, 16);
    const ciphertext = unb64(vault.ciphertext);
    const aad = te.encode(vault.header);
    const key = await argon2AesKey(normalizePassword(password), salt, h.argon2);
    let bytes;
    try { bytes = await gcmDecrypt(key, iv, ciphertext, aad); } catch { fail('auth', 'Wrong password or modified file'); }
    try {
      checkMetadata(meta);
      if (bytes.length !== meta.size) fail('invalid', 'Invalid vault size');
      checkOpenLimits(meta, options.usedOpens, options.now);
      return { bytes, meta, version: 3, kind: 'password' };
    } catch (error) { wipe(bytes); throw error; }
  }

  const isText = info.kind === 'legacy-text';
  const salt = unb64(vault.salt, 64);
  const iv = unb64(vault.iv, 16);
  const ciphertext = unb64(vault.ciphertext);
  const keyLength = isText ? 256 : Number(vault.keyLength || 256);
  const iterations = vault.iterations === undefined || vault.iterations === null ? DEFAULT_PBKDF2_ITERATIONS : Number(vault.iterations);
  const aad = !isText && Number(vault.version) >= 2 ? buildV2Aad(vault) : undefined;
  for (const candidate of legacyPasswordCandidates(password)) {
    const key = await pbkdf2Key(candidate, salt, keyLength, iterations);
    let bytes;
    try { bytes = await gcmDecrypt(key, iv, ciphertext, aad); } catch { continue; }
    try {
      if (!isText) {
        if (info.version === 2 && meta.size !== bytes.length) fail('invalid', 'Invalid vault size');
        checkOpenLimits(meta, options.usedOpens, options.now);
      }
      const outMeta = isText ? { ...meta, fileName: meta.fileName || `text-${Date.now()}.txt`, size: bytes.length } : meta;
      return { bytes, meta: outMeta, version: info.version, kind: info.kind };
    } catch (error) { wipe(bytes); throw error; }
  }
  fail('auth', 'Wrong password or modified file');
}

/** Returns the file text with a new openCount (the only field that may change after creation). */
export function withOpenCount(textOrBytes, openCount) {
  // format 4 has no visible counter: the opens are counted on the device (usedOpensById)
  if (typeof textOrBytes !== 'string' && isSealedVault(textOrBytes)) return toBytes(textOrBytes);
  if (dearmor(textOrBytes)) return textOrBytes;
  const vault = parseJson(textOrBytes);
  if (![PASSWORD_FORMAT_V2, PASSWORD_FORMAT_V3].includes(vault?.format)) fail('invalid', 'Not a password vault');
  vault.openCount = checkedCount(openCount);
  return JSON.stringify(vault);
}

// ------------------------------------------------------------------------------------------------ key files

export const ALG_MLKEM768 = 'ML-KEM-768';
export const ALG_HYBRID = 'ML-KEM-1024+X25519';
const PUBLIC_FORMAT = 'vault-semplice-public-key';
const PRIVATE_FORMAT = 'vault-semplice-private-key';
const PRIVATE_PROTECTION = 'Argon2id+AES-256-GCM';
const KEY_ARGON2 = Object.freeze({ memorySize: 65536, iterations: 3, parallelism: 1, hashLength: 32 });
const privateKeyAad = (algorithm, keyId) => te.encode(`${PRIVATE_FORMAT}|3|${algorithm}|${keyId}`);

async function hybridKeyId(kemPublicKey, x25519PublicKey) { return b64(await sha256(concat(kemPublicKey, x25519PublicKey))); }

/** Fresh key pair kept in memory. Callers must wipe() the secrets when done. */
export async function generateKeyPair(algorithm = ALG_HYBRID) {
  if (algorithm === ALG_MLKEM768) {
    const seed = random(64);
    const { publicKey, secretKey } = ml_kem768.keygen(seed); wipe(seed);
    return { algorithm, publicKey, secretKey, keyId: b64(await sha256(publicKey)) };
  }
  if (algorithm !== ALG_HYBRID) fail('unsupported', 'Unsupported key algorithm');
  const seed = random(64);
  const { publicKey, secretKey } = ml_kem1024.keygen(seed); wipe(seed);
  const xSecret = x25519.utils.randomSecretKey();
  const xPublic = x25519.getPublicKey(xSecret);
  return { algorithm, publicKey, secretKey, x25519PublicKey: xPublic, x25519SecretKey: xSecret, keyId: await hybridKeyId(publicKey, xPublic) };
}

export function exportPublicKey(pair) {
  if (pair.algorithm === ALG_MLKEM768) return JSON.stringify({ format: PUBLIC_FORMAT, version: 1, algorithm: ALG_MLKEM768, keyId: pair.keyId, publicKey: b64(pair.publicKey) });
  return JSON.stringify({ format: PUBLIC_FORMAT, version: 2, algorithm: ALG_HYBRID, keyId: pair.keyId, publicKey: b64(pair.publicKey), x25519PublicKey: b64(pair.x25519PublicKey) });
}

export async function importPublicKey(text) {
  let x;
  try { x = parseJson(text, MAX_KEY_TEXT); } catch { fail('badPublicKey', 'Invalid public key'); }
  if (x?.format !== PUBLIC_FORMAT) fail('badPublicKey', 'Invalid public key');
  if (x.version === 1 && x.algorithm === ALG_MLKEM768) {
    const publicKey = unb64(x.publicKey, 4096);
    if (publicKey.length !== ml_kem768.lengths.publicKey) fail('badPublicKey', 'Invalid public key');
    const keyId = b64(await sha256(publicKey));
    if (x.keyId !== keyId) fail('badPublicKey', 'Invalid public key');
    return { algorithm: ALG_MLKEM768, publicKey, keyId };
  }
  if (x.version === 2 && x.algorithm === ALG_HYBRID) {
    const publicKey = unb64(x.publicKey, 4096);
    const x25519PublicKey = unb64(x.x25519PublicKey, 64);
    if (publicKey.length !== ml_kem1024.lengths.publicKey || x25519PublicKey.length !== 32) fail('badPublicKey', 'Invalid public key');
    const keyId = await hybridKeyId(publicKey, x25519PublicKey);
    if (x.keyId !== keyId) fail('badPublicKey', 'Invalid public key');
    return { algorithm: ALG_HYBRID, publicKey, x25519PublicKey, keyId };
  }
  fail('badPublicKey', 'Invalid public key');
}

/** Encrypts the secret half of a key pair with a password (Argon2id + AES-256-GCM). */
export async function protectPrivateKey(pair, password) {
  const pw = newPassword(password, pair.algorithm !== ALG_MLKEM768);
  if (![ALG_MLKEM768, ALG_HYBRID].includes(pair.algorithm)) fail('unsupported', 'Unsupported key algorithm');
  const actualPublic = (pair.algorithm === ALG_MLKEM768 ? ml_kem768 : ml_kem1024).getPublicKey(pair.secretKey);
  if (!equalBytes(actualPublic, pair.publicKey)) fail('badPrivateKey', 'Inconsistent key pair');
  const actualId = pair.algorithm === ALG_MLKEM768 ? b64(await sha256(actualPublic)) : await hybridKeyId(actualPublic, x25519.getPublicKey(pair.x25519SecretKey));
  if (actualId !== pair.keyId || (pair.algorithm === ALG_HYBRID && !equalBytes(x25519.getPublicKey(pair.x25519SecretKey),pair.x25519PublicKey)))
    fail('badPrivateKey', 'Inconsistent key pair');
  const salt = random(16);
  const nonce = random(12);
  if (pair.algorithm === ALG_MLKEM768) {
    // Version 2 file, byte-compatible with the keys made before format 3.
    const key = await argon2AesKey(pw, salt, KEY_ARGON2);
    const encrypted = await gcmEncrypt(key, nonce, pair.secretKey);
    return JSON.stringify({ format: PRIVATE_FORMAT, version: 2, keyType: 'private-only', algorithm: ALG_MLKEM768, protection: PRIVATE_PROTECTION, keyId: pair.keyId, argon2: KEY_ARGON2, salt: b64(salt), nonce: b64(nonce), encryptedPrivateKey: b64(encrypted) });
  }
  const secret = concat(pair.secretKey, pair.x25519SecretKey);
  try {
    const key = await argon2AesKey(pw, salt, KEY_ARGON2);
    const encrypted = await gcmEncrypt(key, nonce, secret, privateKeyAad(ALG_HYBRID, pair.keyId));
    return JSON.stringify({ format: PRIVATE_FORMAT, version: 3, keyType: 'private-only', algorithm: ALG_HYBRID, protection: PRIVATE_PROTECTION, keyId: pair.keyId, argon2: KEY_ARGON2, salt: b64(salt), nonce: b64(nonce), encryptedPrivateKey: b64(encrypted) });
  } finally { wipe(secret); }
}

/** Metadata of a private key file, without the password. */
export function inspectPrivateKey(text) {
  let x;
  try { x = parseJson(extractJsonObject(text), MAX_KEY_TEXT); } catch { fail('badPrivateKey', 'Invalid private key file'); }
  const okV12 = [1, 2].includes(x?.version) && x.algorithm === ALG_MLKEM768;
  const okV3 = x?.version === 3 && x.algorithm === ALG_HYBRID;
  if (x?.format !== PRIVATE_FORMAT || !(okV12 || okV3) || typeof x.keyId !== 'string' || !(x.encryptedPrivateKey || x.ciphertext)) fail('badPrivateKey', 'Invalid private key file');
  return { version: x.version, algorithm: x.algorithm, keyId: x.keyId, keyType: x.keyType || 'legacy-private-key' };
}

/** Pulls the first {...} JSON object out of pasted text (e-mail quoting, PDF copies, extra lines). */
export function extractJsonObject(text) {
  if (typeof text !== 'string' || text.length > MAX_RECAP_TEXT) fail('invalid', 'Invalid or oversized document');
  const s = text;
  const start = s.indexOf('{');
  const end = s.lastIndexOf('}');
  return start >= 0 && end > start ? s.slice(start, end + 1) : s;
}

/**
 * Unlocks a private key file. The returned object holds secret keys: wipe(k.secretKey, k.x25519SecretKey) after use.
 */
export async function unlockPrivateKey(text, password, options = {}) {
  let x;
  try { x = parseJson(extractJsonObject(text), MAX_KEY_TEXT); } catch { fail('unlock', UNLOCK); }
  const info = inspectPrivateKey(JSON.stringify(x));
  if (x.protection !== PRIVATE_PROTECTION) fail('unlock', UNLOCK);
  const p = checkArgon2(x.argon2);
  const salt = unb64(x.salt, 64);
  const nonce = unb64(x.nonce, 16);
  const encrypted = unb64(x.encryptedPrivateKey || x.ciphertext, 8192);
  const isHybrid = info.algorithm === ALG_HYBRID;
  const aad = isHybrid ? privateKeyAad(ALG_HYBRID, x.keyId) : undefined;
  for (const candidate of (isHybrid && options.allowLegacyPasswordForms !== true ? normalizedPasswordCandidates(password) : tolerantPasswordCandidates(password))) {
    const pass = te.encode(candidate);
    let raw; let secret;
    try {
      raw = await argon2Raw(pass, salt, p);
      secret = await gcmDecrypt(await aesKey(raw), nonce, encrypted, aad);
      if (isHybrid) {
        if (secret.length !== ml_kem1024.lengths.secretKey + 32) throw new Error();
        const secretKey = secret.slice(0, ml_kem1024.lengths.secretKey);
        const x25519SecretKey = secret.slice(ml_kem1024.lengths.secretKey);
        try {
          const publicKey = ml_kem1024.getPublicKey(secretKey);
          const x25519PublicKey = x25519.getPublicKey(x25519SecretKey);
          if (await hybridKeyId(publicKey, x25519PublicKey) !== x.keyId) throw new Error();
          return { algorithm: ALG_HYBRID, keyId: x.keyId, publicKey, secretKey, x25519PublicKey, x25519SecretKey };
        } catch (error) { wipe(secretKey, x25519SecretKey); throw error; }
      }
      if (secret.length !== ml_kem768.lengths.secretKey) throw new Error();
      const publicKey = ml_kem768.getPublicKey(secret);
      if (x.publicKey && !equalBytes(publicKey, unb64(x.publicKey, 4096))) throw new Error();
      if (b64(await sha256(publicKey)) !== x.keyId) throw new Error();
      const secretKey = secret; secret = null;
      return { algorithm: ALG_MLKEM768, keyId: x.keyId, publicKey, secretKey };
    } catch {
      // wrong password form: try the next one
    } finally { wipe(pass, raw, secret); }
  }
  fail('unlock', UNLOCK);
}

/**
 * Generates a key pair, writes both key files and checks that the private file unlocks, without ever
 * returning the secret keys to the caller.
 * @returns {Promise<{publicKeyText: string, privateKeyText: string, keyId: string, algorithm: string}>}
 */
export async function createKeyFiles(password, algorithm = ALG_HYBRID) {
  newPassword(password);
  const pair = await generateKeyPair(algorithm);
  try {
    const publicKeyText = exportPublicKey(pair);
    const privateKeyText = await protectPrivateKey(pair, password);
    const check = await unlockPrivateKey(privateKeyText, password);
    const same = check.keyId === pair.keyId;
    wipe(check.secretKey, check.x25519SecretKey);
    if (!same) fail('selfTest', 'Private key self-test failed');
    return { publicKeyText, privateKeyText, keyId: pair.keyId, algorithm: pair.algorithm };
  } finally { wipe(pair.secretKey, pair.x25519SecretKey); }
}

// ------------------------------------------------------------------------------------------------ post-quantum vaults

const PQ2_MAGIC = 'VSVLT2PQ';
const PQ3_MAGIC = 'VSVLT3PQ';
const HKDF_INFO_V2 = te.encode('Vault Semplice v2 ML-KEM-768 wrapping key');
const HKDF_INFO_V3 = te.encode('Vault Semplice v3 ML-KEM-1024+X25519 wrapping key');

async function hkdfAesKey(ikm, salt, info, hash) {
  const base = await subtle().importKey('raw', ikm, 'HKDF', false, ['deriveKey']);
  return subtle().deriveKey({ name: 'HKDF', hash, salt, info }, base, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
}

/** X-Wing style combiner: both shared secrets, the ephemeral and the recipient X25519 keys, and the ML-KEM ciphertext. */
const hybridIkm = (kemSecret, ecdhSecret, ephemeralPublic, recipientX25519, kemCiphertext) => concat(kemSecret, ecdhSecret, ephemeralPublic, recipientX25519, kemCiphertext);

function writeContainer(magic, headerBytes, parts) {
  const out = new Uint8Array(12 + headerBytes.length + parts.reduce((n, p) => n + p.length, 0));
  out.set(te.encode(magic));
  new DataView(out.buffer).setUint32(8, headerBytes.length, false);
  let o = 12; out.set(headerBytes, o); o += headerBytes.length;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}

/**
 * Encrypts bytes for a recipient public key (the object from importPublicKey or generateKeyPair).
 * Hybrid keys give a sealed VSVLT4PQ file (metadata inside the encryption); old ML-KEM-768 keys a VSVLT2PQ
 * one, so the old apps of whoever still uses such a key can open it.
 */
export async function encryptPostQuantum(bytes, metadata, recipient) {
  bytes = toBytes(bytes);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  const fileName = String(metadata?.fileName ?? '');
  const mimeType = String(metadata?.mimeType || 'application/octet-stream');
  const fileKey = random(32);
  const fileNonce = random(12);
  const wrapNonce = random(12);
  const hkdfSalt = random(32);
  let kemSecret; let ecdhSecret; let ephemeral; let ikm;
  try {
    if (recipient.algorithm === ALG_MLKEM768) {
      const kem = ml_kem768.encapsulate(recipient.publicKey); kemSecret = kem.sharedSecret;
      const legacyV2 = metadata?.__legacyV2 === true;
      const header = { version: 2, mode: 'post-quantum', ...(legacyV2 ? {} : { headerAuthentication: 'AES-GCM-AAD' }), algorithms: { kem: ALG_MLKEM768, kdf: 'HKDF-SHA-256', content: 'AES-256-GCM', wrap: 'AES-256-GCM' }, recipientKeyId: recipient.keyId, fileName, mimeType, createdAt: new Date().toISOString(), originalSize: bytes.length, lengths: { kemCiphertext: kem.cipherText.length, hkdfSalt: 32, wrapNonce: 12, wrappedKey: 48, fileNonce: 12, ciphertext: bytes.length + 16 } };
      const hb = te.encode(JSON.stringify(header));
      if (hb.length > MAX_HEADER) fail('invalid', 'Header too large');
      const aad = legacyV2 ? undefined : hb;
      const encryptedFile = await gcmEncrypt(await aesKey(fileKey), fileNonce, bytes, aad);
      const wrappedKey = await gcmEncrypt(await hkdfAesKey(kemSecret, hkdfSalt, HKDF_INFO_V2, 'SHA-256'), wrapNonce, fileKey, aad);
      return writeContainer(PQ2_MAGIC, hb, [kem.cipherText, hkdfSalt, wrapNonce, wrappedKey, fileNonce, encryptedFile]);
    }
    if (recipient.algorithm !== ALG_HYBRID) fail('badPublicKey', 'Invalid public key');
    if (metadata?.__formatV3 !== true) {
      const plain = sealPayload({ fileName, mimeType, size: bytes.length, createdAt: new Date().toISOString() }, bytes);
      try { return await hybridSeal(plain, recipient, te.encode(PQ4_MAGIC), HKDF_INFO_V4, true); } finally { wipe(plain); }
    }
    const kem = ml_kem1024.encapsulate(recipient.publicKey); kemSecret = kem.sharedSecret;
    ephemeral = x25519.utils.randomSecretKey();
    const ephemeralPublic = x25519.getPublicKey(ephemeral);
    ecdhSecret = x25519.getSharedSecret(ephemeral, recipient.x25519PublicKey);
    if (ecdhSecret.every((b) => b === 0)) fail('badPublicKey', 'Invalid public key');
    const header = { version: 3, mode: 'post-quantum', headerAuthentication: 'AES-GCM-AAD', algorithms: { kem: ALG_HYBRID, kdf: 'HKDF-SHA-512', content: 'AES-256-GCM', wrap: 'AES-256-GCM' }, recipientKeyId: recipient.keyId, fileName, mimeType, createdAt: new Date().toISOString(), originalSize: bytes.length, lengths: { kemCiphertext: kem.cipherText.length, ephemeralPublicKey: 32, hkdfSalt: 32, wrapNonce: 12, wrappedKey: 48, fileNonce: 12, ciphertext: bytes.length + 16 } };
    const hb = te.encode(JSON.stringify(header));
    if (hb.length > MAX_HEADER) fail('invalid', 'Header too large');
    ikm = hybridIkm(kemSecret, ecdhSecret, ephemeralPublic, recipient.x25519PublicKey, kem.cipherText);
    const encryptedFile = await gcmEncrypt(await aesKey(fileKey), fileNonce, bytes, hb);
    const wrappedKey = await gcmEncrypt(await hkdfAesKey(ikm, hkdfSalt, HKDF_INFO_V3, 'SHA-512'), wrapNonce, fileKey, hb);
    return writeContainer(PQ3_MAGIC, hb, [kem.cipherText, ephemeralPublic, hkdfSalt, wrapNonce, wrappedKey, fileNonce, encryptedFile]);
  } finally { wipe(fileKey, kemSecret, ecdhSecret, ephemeral, ikm); }
}

export const isPostQuantumVault = (bytes) => { const u = toBytes(bytes); return u.length >= 12 && (startsWith(u, PQ2_MAGIC) || startsWith(u, PQ3_MAGIC) || startsWith(u, PQ4_MAGIC)); };

export function parsePostQuantum(bytes) {
  const u = toBytes(bytes);
  const v3 = startsWith(u, PQ3_MAGIC);
  if (u.length < 12 || !(v3 || startsWith(u, PQ2_MAGIC))) fail('unsupported', 'Unsupported vault');
  const n = new DataView(u.buffer, u.byteOffset, u.byteLength).getUint32(8, false);
  if (!n || n > MAX_HEADER || 12 + n > u.length) fail('invalid', 'Invalid vault');
  let h;
  try { h = JSON.parse(td.decode(u.subarray(12, 12 + n))); } catch { fail('invalid', 'Invalid vault'); }
  const a = h?.algorithms;
  const expected = v3
    ? { kemCiphertext: ml_kem1024.lengths.cipherText, ephemeralPublicKey: 32, hkdfSalt: 32, wrapNonce: 12, wrappedKey: 48, fileNonce: 12 }
    : { kemCiphertext: ml_kem768.lengths.cipherText, hkdfSalt: 32, wrapNonce: 12, wrappedKey: 48, fileNonce: 12 };
  const goodAlgs = v3
    ? h?.version === 3 && a?.kem === ALG_HYBRID && a?.kdf === 'HKDF-SHA-512'
    : h?.version === 2 && a?.kem === ALG_MLKEM768 && a?.kdf === 'HKDF-SHA-256';
  if (!goodAlgs || h.mode !== 'post-quantum' || a?.content !== 'AES-256-GCM' || a?.wrap !== 'AES-256-GCM' || (h.headerAuthentication !== undefined && h.headerAuthentication !== 'AES-GCM-AAD')) fail('unsupported', 'Unsupported vault');
  const l = h.lengths;
  for (const [k, v] of Object.entries(expected)) if (!Number.isSafeInteger(l?.[k]) || l[k] !== v) fail('invalid', 'Invalid vault');
  if (!Number.isSafeInteger(l.ciphertext) || l.ciphertext < 16 || l.ciphertext > MAX_FILE + 16 || h.originalSize !== l.ciphertext - 16) fail('invalid', 'Invalid vault');
  const order = [...Object.keys(expected), 'ciphertext'];
  if (Object.keys(l).length !== order.length) fail('invalid', 'Invalid vault');
  const total = 12 + n + order.reduce((s, k) => s + l[k], 0);
  if (total !== u.length) fail('invalid', 'Invalid vault');
  let o = 12 + n;
  const parts = {};
  for (const k of order) { parts[k] = u.subarray(o, o + l[k]); o += l[k]; }
  return { version: v3 ? 3 : 2, header: h, headerBytes: u.subarray(12, 12 + n), ...parts };
}

export function inspectPostQuantum(bytes) {
  const u = toBytes(bytes);
  if (startsWith(u, PQ4_MAGIC)) {
    if (u.length < 8 + HYB_HEAD + 16 + 4 || u.length > 8 + HYB_HEAD + 16 + MAX_SEALED_PAYLOAD) fail('invalid', 'Invalid vault');
    // format 4: no recipient, name, type, size or date outside the encryption
    return { version: 4, mode: 'post-quantum', algorithm: ALG_HYBRID, sealed: true, recipientKeyId: null, headerAuthentication: 'sealed', fileName: null, mimeType: null, originalSize: null, createdAt: null };
  }
  const { header, version } = parsePostQuantum(bytes);
  return { version, mode: header.mode, algorithm: header.algorithms.kem, recipientKeyId: header.recipientKeyId, headerAuthentication: header.headerAuthentication || 'legacy-v2', fileName: header.fileName, mimeType: header.mimeType, originalSize: header.originalSize, createdAt: header.createdAt };
}

/** Decrypts a post-quantum container with an unlocked key (from unlockPrivateKey). Does not wipe the key. */
export async function decryptPostQuantum(bytes, key) {
  const u4 = toBytes(bytes);
  if (startsWith(u4, PQ4_MAGIC)) {
    inspectPostQuantum(u4);
    const plain = await hybridOpen(u4, 8, u4.subarray(0, 8), key, HKDF_INFO_V4);
    try { const { meta, bytes: out } = unsealPayload(plain); return { bytes: out, meta, version: 4, headerAuthenticated: true }; } finally { wipe(plain); }
  }
  const p = parsePostQuantum(bytes);
  if (key.keyId && p.header.recipientKeyId !== key.keyId) fail('unlock', UNLOCK);
  let kemSecret; let ecdhSecret; let ikm; let fileKey;
  try {
    let wrapKey;
    if (p.version === 3) {
      if (key.algorithm !== ALG_HYBRID) fail('unlock', UNLOCK);
      kemSecret = ml_kem1024.decapsulate(p.kemCiphertext, key.secretKey);
      ecdhSecret = x25519.getSharedSecret(key.x25519SecretKey, p.ephemeralPublicKey);
      const x25519PublicKey = key.x25519PublicKey || x25519.getPublicKey(key.x25519SecretKey);
      ikm = hybridIkm(kemSecret, ecdhSecret, p.ephemeralPublicKey, x25519PublicKey, p.kemCiphertext);
      wrapKey = await hkdfAesKey(ikm, p.hkdfSalt, HKDF_INFO_V3, 'SHA-512');
      fileKey = await gcmDecrypt(wrapKey, p.wrapNonce, p.wrappedKey, p.headerBytes);
      const bytesOut = await gcmDecrypt(await aesKey(fileKey), p.fileNonce, p.ciphertext, p.headerBytes);
      return { bytes: bytesOut, meta: p.header, version: 3, headerAuthenticated: true };
    }
    if (key.algorithm !== ALG_MLKEM768) fail('unlock', UNLOCK);
    kemSecret = ml_kem768.decapsulate(p.kemCiphertext, key.secretKey);
    wrapKey = await hkdfAesKey(kemSecret, p.hkdfSalt, HKDF_INFO_V2, 'SHA-256');
    let aad = p.headerBytes;
    try { fileKey = await gcmDecrypt(wrapKey, p.wrapNonce, p.wrappedKey, aad); } catch {
      // Explicit authenticated writers must never fall back. Markerless early
      // writers exist both with and without AAD, so those remain readable.
      if (p.header.headerAuthentication !== undefined) fail('unlock', UNLOCK);
      aad = undefined;
      fileKey = await gcmDecrypt(wrapKey, p.wrapNonce, p.wrappedKey);
    }
    const bytesOut = await gcmDecrypt(await aesKey(fileKey), p.fileNonce, p.ciphertext, aad);
    return { bytes: bytesOut, meta: p.header, version: 2, headerAuthenticated: aad !== undefined };
  } catch (error) {
    if (error instanceof VaultError) throw error;
    fail('unlock', UNLOCK);
  } finally { wipe(kemSecret, ecdhSecret, ikm, fileKey); }
}

/**
 * Unlock + decrypt in one call: the secret key exists only inside this function and is wiped before it returns.
 * This is what the site's worker and the apps call, so the private key never reaches the user interface.
 */
export async function openPostQuantum(bytes, privateKeyText, password, options = {}) {
  const vaultInfo = inspectPostQuantum(bytes);
  const keyInfo = inspectPrivateKey(privateKeyText);
  // format 4 does not show the recipient: a wrong key is found when its capsule does not open
  const mismatch = vaultInfo.version === 4 ? keyInfo.algorithm !== ALG_HYBRID : vaultInfo.recipientKeyId !== keyInfo.keyId;
  if (mismatch) fail('keyMismatch', 'This private key is not the one the vault was made for');
  const key = await unlockPrivateKey(privateKeyText, password, options);
  try { return await decryptPostQuantum(bytes, key); } finally { wipe(key.secretKey, key.x25519SecretKey); }
}

/** Encrypts for the public key file text. */
export async function encryptForPublicKey(bytes, metadata, publicKeyText) {
  return encryptPostQuantum(bytes, metadata, await importPublicKey(publicKeyText));
}

// ------------------------------------------------------------------------------------------------ Core Lock

const CL1_MAGIC = 'VSCORELK1';
const CL2_MAGIC = 'VSCORELK2';
const RECAP_FORMAT = 'vault-semplice-core-recap';
const recapAad = (containerId) => te.encode(`${RECAP_FORMAT}|2|${containerId}`);

const RECAP_INTRO = [
  'ATTENZIONE (IT): questo documento contiene TUTTE le chiavi necessarie per decifrare',
  "il file .vault collegato. Conservalo in un posto DIVERSO dal file .vault. Chiunque",
  "abbia sia questo documento sia il file .vault puo' decifrare il contenuto. Non",
  'modificare, rinominare o riordinare le righe: la decifratura richiede la sequenza',
  'esatta e originale.',
  '',
  'WARNING (EN): this document contains ALL the keys required to decrypt the linked',
  '.vault file. Keep it in a place DIFFERENT from the .vault file. Anyone holding both',
  'this document and the .vault file can decrypt the content. Do not edit, rename or',
  'reorder the lines below: decryption needs the exact original sequence.',
];
const RECAP_OUTRO = [
  '--- FINE DOCUMENTO / END OF DOCUMENT ---',
  '',
  'Vault Semplice riconosce automaticamente il file .vault Core Lock: nella sezione',
  '"Apri un vault" carica il file .vault e questo documento per recuperare il',
  'contenuto originale. / Vault Semplice automatically recognizes the Core Lock',
  '.vault file: in the "Open a vault" section upload the .vault file and this',
  'document to recover the original content.',
];

// The document is read line by line: a line break inside a file name could look like one more layer and make
// the vault impossible to open. The exact name is still inside the vault.
const oneLine = (name) => name.replace(/[\u0000-\u001f\u007f-\u009f\u2028\u2029]+/g, ' ');

function recapLine(r) {
  const tag = `LAYER ${r.index}${r.index === 0 ? ' (MASTER)' : ''}`;
  if (r.algo === ALG_HYBRID) return `${tag} | ${ALG_HYBRID} | secretKey=${r.secretKey} | x25519SecretKey=${r.x25519SecretKey} | keyId=${r.keyId}`;
  if (r.algo === ALG_MLKEM768) return `${tag} | ${ALG_MLKEM768} | secretKey=${r.secretKey} | keyId=${r.keyId}`;
  return `${tag} | AES-256-GCM | key=${r.key} | iv=${r.iv}`;
}

export function parseRecapLines(text) {
  const records = [];
  if (typeof text !== 'string' || text.length > MAX_RECAP_TEXT) fail('invalid', 'Recovery document too large');
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.trim();
    if (!line.startsWith('LAYER')) continue;
    const bar = line.indexOf('|');
    if (bar === -1) continue;
    const m = line.slice(0, bar).trim().match(/^LAYER\s+(\d+)/);
    if (!m) continue;
    const parts = line.slice(bar + 1).split('|').map((p) => p.trim());
    const fields = Object.create(null);
    for (const part of parts.slice(1)) {
      const eq = part.indexOf('=');
      if (eq <= 0) continue;
      const key = part.slice(0, eq).trim();
      if (!['key','iv','secretKey','keyId','x25519SecretKey'].includes(key) || Object.hasOwn(fields,key)) fail('invalid','Invalid recovery record');
      fields[key] = part.slice(eq + 1).trim();
    }
    if (records.length >= 1001) fail('invalid', 'Too many recovery layers');
    records.push({ index: Number(m[1]), algo: parts[0], ...fields });
  }
  return records;
}

async function aesLayer(bytes, aad) {
  const key = random(32); const iv = random(12);
  try {
    const ciphertext = await gcmEncrypt(await aesKey(key, ['encrypt']), iv, bytes, aad);
    return { ciphertext, record: { algo: 'AES-256-GCM', key: b64(key), iv: b64(iv) } };
  } finally { wipe(key); }
}
async function aesUnlayer(bytes, record, aad) {
  const key = unb64(record.key, 64);
  try { return await gcmDecrypt(await aesKey(key, ['decrypt']), unb64(record.iv, 16), bytes, aad); } finally { wipe(key); }
}

/**
 * Core Lock 2: 50-1000 layers of AES-256-GCM or hybrid ML-KEM-1024+X25519, every key written into a
 * recovery document that is itself encrypted with a password (Argon2id). The .vault alone or the
 * document alone reveal nothing; the document no longer holds readable keys.
 * Kept for tests and sample files: new vaults are Core Lock 3 (coreLockEncrypt).
 * @returns {Promise<{container: Uint8Array, recap: string, layerCount: number, containerId: string}>}
 */
export async function coreLockEncryptV2(bytes, meta, recapPassword, options = {}) {
  bytes = toBytes(bytes);
  newPassword(recapPassword);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  if (options.layerCount !== undefined && (!Number.isSafeInteger(options.layerCount) || options.layerCount < 1 || options.layerCount > 1000))
    fail('invalid', 'Invalid layer count');
  const layerCount = options.layerCount ?? 50 + randomInt(951);
  const onProgress = typeof options.onProgress === 'function' ? options.onProgress : null;
  const containerId = uuid();
  const header = {
    mode: 'core-lock', version: 2, containerId,
    fileName: String(meta?.fileName || 'file'), mimeType: String(meta?.mimeType || 'application/octet-stream'),
    originalSize: bytes.length, layerCount, createdAt: new Date().toISOString(),
    layerAuthentication: 'AES-GCM-AAD', recapProtection: PRIVATE_PROTECTION,
  };
  const headerBytes = te.encode(JSON.stringify(header));
  if (headerBytes.length > MAX_HEADER) fail('invalid', 'Header too large');
  const records = [];
  const master = await aesLayer(bytes, headerBytes);
  let current = master.ciphertext;
  records.push({ index: 0, ...master.record });
  const every = Math.max(1, Math.floor(layerCount / 100));
  for (let i = 1; i <= layerCount; i += 1) {
    if (randomInt(2) === 0) {
      const pair = await generateKeyPair(ALG_HYBRID);
      try {
        current = await encryptPostQuantum(current, { fileName: '', mimeType: 'application/octet-stream' }, pair);
        records.push({ index: i, algo: ALG_HYBRID, secretKey: b64(pair.secretKey), x25519SecretKey: b64(pair.x25519SecretKey), keyId: pair.keyId });
      } finally { wipe(pair.secretKey, pair.x25519SecretKey); }
    } else {
      const layer = await aesLayer(current, headerBytes);
      current = layer.ciphertext;
      records.push({ index: i, ...layer.record });
    }
    if (onProgress && (i % every === 0 || i === layerCount)) onProgress(Math.round((i / layerCount) * 100));
  }
  const container = new Uint8Array(9 + 4 + headerBytes.length + current.length);
  container.set(te.encode(CL2_MAGIC), 0);
  new DataView(container.buffer).setUint32(9, headerBytes.length, false);
  container.set(headerBytes, 13);
  container.set(current, 13 + headerBytes.length);

  const recapText = [
    '=== VAULT SEMPLICE — CORE LOCK 2 — DOCUMENTO DI RECUPERO / RECOVERY DOCUMENT ===', '',
    `File originale / Original file: ${oneLine(header.fileName)}`,
    `Creato il / Created at: ${header.createdAt}`,
    `Contenitore / Container: ${containerId}`,
    `Numero di strati / Layer count: ${layerCount} (+1 strato master / +1 master layer)`, '',
    ...RECAP_INTRO, '',
    '--- SEQUENZA STRATI / LAYER SEQUENCE ---',
    ...records.map(recapLine),
    ...RECAP_OUTRO,
  ].join('\n');
  const recapBytes = te.encode(recapText);
  records.length = 0;
  const salt = random(16); const nonce = random(12);
  try {
    const key = await argon2AesKey(normalizePassword(recapPassword), salt, KEY_ARGON2);
    const ciphertext = await gcmEncrypt(key, nonce, recapBytes, recapAad(containerId));
    const recap = JSON.stringify({
      format: RECAP_FORMAT, version: 2, containerId, fileName: header.fileName, layerCount, createdAt: header.createdAt,
      protection: PRIVATE_PROTECTION, argon2: KEY_ARGON2, salt: b64(salt), nonce: b64(nonce), ciphertext: b64(ciphertext),
    }, null, 1);
    return { container, recap, layerCount, containerId };
  } finally { wipe(recapBytes); }
}

/**
 * Core Lock 3 (format 4): like Core Lock 2, but the container shows only its magic and a random
 * 16-byte container id, and the recovery document is an opaque block (no file name, date or layer
 * count readable). The master layer holds the sealed payload with the file metadata.
 * @returns {Promise<{container: Uint8Array, recap: string, layerCount: number, containerId: string}>}
 */
export async function coreLockEncrypt(bytes, meta, recapPassword, options = {}) {
  bytes = toBytes(bytes);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  newPassword(recapPassword);
  if (bytes.length > MAX_FILE) fail('tooLarge', 'File too large');
  if (options.layerCount !== undefined && (!Number.isSafeInteger(options.layerCount) || options.layerCount < 1 || options.layerCount > 1000))
    fail('invalid', 'Invalid layer count');
  const layerCount = options.layerCount ?? 50 + randomInt(951);
  const onProgress = typeof options.onProgress === 'function' ? options.onProgress : null;
  const containerId = random(16);
  const lead = concat(te.encode(CL3_MAGIC), containerId);
  const fileMeta = {
    fileName: String(meta?.fileName || 'file'), mimeType: String(meta?.mimeType || 'application/octet-stream'),
    size: bytes.length, createdAt: new Date().toISOString(),
  };
  const plain = sealPayload(fileMeta, bytes);
  const records = [];
  let current;
  try {
    const master = await aesLayer(plain, lead);
    current = master.ciphertext;
    records.push({ index: 0, ...master.record });
  } finally { wipe(plain); }
  const every = Math.max(1, Math.floor(layerCount / 100));
  for (let i = 1; i <= layerCount; i += 1) {
    if (randomInt(2) === 0) {
      const pair = await generateKeyPair(ALG_HYBRID);
      try {
        current = await hybridSeal(current, pair, lead, HKDF_INFO_CL3, false);
        records.push({ index: i, algo: ALG_HYBRID, secretKey: b64(pair.secretKey), x25519SecretKey: b64(pair.x25519SecretKey), keyId: pair.keyId });
      } finally { wipe(pair.secretKey, pair.x25519SecretKey); }
    } else {
      const layer = await aesLayer(current, lead);
      current = layer.ciphertext;
      records.push({ index: i, ...layer.record });
    }
    if (onProgress && (i % every === 0 || i === layerCount)) onProgress(Math.round((i / layerCount) * 100));
  }
  const container = concat(lead, current);

  const idHex = [...containerId].map((b) => b.toString(16).padStart(2, '0')).join('');
  const recapText = [
    '=== VAULT SEMPLICE — CORE LOCK 3 — DOCUMENTO DI RECUPERO / RECOVERY DOCUMENT ===', '',
    `File originale / Original file: ${oneLine(fileMeta.fileName)}`,
    `Creato il / Created at: ${fileMeta.createdAt}`,
    `Contenitore / Container: ${idHex}`,
    `Numero di strati / Layer count: ${layerCount} (+1 strato master / +1 master layer)`, '',
    ...RECAP_INTRO, '',
    '--- SEQUENZA STRATI / LAYER SEQUENCE ---',
    ...records.map(recapLine),
    ...RECAP_OUTRO,
  ].join('\n');
  const recapBytes = te.encode(recapText);
  records.length = 0;
  const head = new Uint8Array(RECAP3_HEAD);
  head.set(te.encode(RECAP3_MAGIC), 0);
  head.set(containerId, 8);
  head.set(u32(KEY_ARGON2.memorySize), 24);
  head[28] = KEY_ARGON2.iterations;
  head[29] = KEY_ARGON2.parallelism;
  const salt = random(16); const nonce = random(12);
  head.set(salt, 30); head.set(nonce, 46);
  try {
    const key = await argon2AesKey(normalizePassword(recapPassword), salt, KEY_ARGON2);
    const ciphertext = await gcmEncrypt(key, nonce, recapBytes, head);
    const body = b64(concat(head, ciphertext)).replace(/.{1,64}/g, '$&\n').trimEnd();
    const recap = [
      'Vault Semplice - Core Lock',
      'Documento di recupero: conservalo in un posto diverso dal file .vault. Serve anche la sua password.',
      'Recovery document: keep it apart from the .vault file. Its password is needed too.',
      '',
      RECAP3_BEGIN, body, RECAP3_END, '',
    ].join('\n');
    return { container, recap, layerCount, containerId: idHex };
  } finally { wipe(recapBytes); }
}

/** The binary block of a Core Lock 3 recovery document, or null when the text is not one. */
function readRecap3(text) {
  if (typeof text !== 'string' || text.length > MAX_RECAP_TEXT) return null;
  const s = text;
  const a = s.indexOf(RECAP3_BEGIN);
  const b = s.indexOf(RECAP3_END, a + 1);
  if (a < 0 || b < 0) return null;
  let u;
  try { u = unb64(s.slice(a + RECAP3_BEGIN.length, b), MAX_RECAP_BINARY); } catch { return null; }
  if (u.length < RECAP3_HEAD + 16 || !startsWith(u, RECAP3_MAGIC)) return null;
  return u;
}

async function unlockRecap3(recapText, password, containerId, options = {}) {
  const u = readRecap3(recapText);
  if (!u) fail('recapMismatch', 'This recovery document belongs to another Core Lock vault');
  if (!equalBytes(u.subarray(8, 24), containerId)) fail('recapMismatch', 'This recovery document belongs to another Core Lock vault');
  const p = checkArgon2({ memorySize: readU32(u, 24), iterations: u[28], parallelism: u[29] });
  const head = u.subarray(0, RECAP3_HEAD);
  const salt = u.subarray(30, 46); const nonce = u.subarray(46, 58);
  const ct = u.subarray(RECAP3_HEAD);
  for (const candidate of (options.allowLegacyPasswordForms === true ? tolerantPasswordCandidates(password) : normalizedPasswordCandidates(password))) {
    try {
      const key = await argon2AesKey(candidate, salt, p);
      const plain = await gcmDecrypt(key, nonce, ct, head);
      try { return td.decode(plain); } finally { wipe(plain); }
    } catch { /* next form */ }
  }
  fail('recapPassword', 'Wrong recovery document password');
}

async function coreLockDecrypt3(u, recapText, recapPassword, onProgress, options) {
  if (u.length < 25 + 16 || u.length > MAX_SEALED_CONTAINER) fail('invalid', 'Invalid Core Lock vault');
  const lead = u.subarray(0, 25);
  const text = await unlockRecap3(recapText, recapPassword, u.subarray(9, 25), options);
  try {
    const records = parseRecapLines(text);
    const layerCount = records.length - 1;
    if (layerCount < 1 || layerCount > 1000) throw new Error();
    const byIndex = new Map(records.map((r) => [r.index, r]));
    if (byIndex.size !== records.length) throw new Error();
    let current = u.slice(25);
    const every = Math.max(1, Math.floor(layerCount / 100));
    for (let i = layerCount; i >= 1; i -= 1) {
      const r = byIndex.get(i);
      if (!r) throw new Error();
      if (r.algo === ALG_HYBRID) {
        const key = { algorithm: ALG_HYBRID, secretKey: unb64(r.secretKey, 8192), x25519SecretKey: unb64(r.x25519SecretKey, 64) };
        try { current = await hybridOpen(current, 0, lead, key, HKDF_INFO_CL3); } finally { wipe(key.secretKey, key.x25519SecretKey); }
      } else if (r.algo === 'AES-256-GCM') {
        current = await aesUnlayer(current, r, lead);
      } else throw new Error();
      if (onProgress && (i % every === 0 || i === 1)) onProgress(Math.round(((layerCount - i + 1) / layerCount) * 100));
    }
    const master = byIndex.get(0);
    if (!master || master.algo !== 'AES-256-GCM') throw new Error();
    const plain = await aesUnlayer(current, master, lead);
    try {
      const { meta, bytes } = unsealPayload(plain);
      return { bytes, fileName: meta.fileName || 'file', mimeType: meta.mimeType || 'application/octet-stream', meta: { ...meta, layerCount }, version: 3 };
    } finally { wipe(plain); }
  } catch (error) {
    if (error instanceof VaultError && !['unlock', 'keyMismatch', 'invalid'].includes(error.code)) throw error;
    fail('unlock', UNLOCK);
  }
}

export function isCoreLockVault(bytes) { const u = toBytes(bytes); return u.length >= 13 && (startsWith(u, CL1_MAGIC) || startsWith(u, CL2_MAGIC) || startsWith(u, CL3_MAGIC)); }

export function inspectCoreLock(bytes) {
  const u = toBytes(bytes);
  if (startsWith(u, CL3_MAGIC)) {
    if (u.length < 25 + 16 || u.length > MAX_SEALED_CONTAINER) fail('invalid', 'Invalid Core Lock vault');
    // version 3: only the random container id is visible (it pairs the vault with its document)
    return { version: 3, sealed: true, header: null, containerId: [...u.subarray(9, 25)].map((b) => b.toString(16).padStart(2, '0')).join(''), body: u.subarray(25) };
  }
  const version = startsWith(u, CL2_MAGIC) ? 2 : startsWith(u, CL1_MAGIC) ? 1 : 0;
  if (!version || u.length < 13) fail('invalid', 'Invalid Core Lock vault');
  const n = new DataView(u.buffer, u.byteOffset, u.byteLength).getUint32(9, false);
  if (!n || n > MAX_HEADER || 13 + n > u.length) fail('invalid', 'Invalid Core Lock vault');
  let header;
  try { header = JSON.parse(td.decode(u.subarray(13, 13 + n))); } catch { fail('invalid', 'Invalid Core Lock vault'); }
  if (header?.mode !== 'core-lock' || header.version !== version || !Number.isSafeInteger(header.layerCount) || header.layerCount < 1 || header.layerCount > 1000) fail('invalid', 'Invalid Core Lock vault');
  return { version, header, headerBytes: u.subarray(13, 13 + n), body: u.subarray(13 + n) };
}

/** True when the recovery document is a protected (Core Lock 2) one that needs its password. */
export function recapNeedsPassword(recapText) {
  if (readRecap3(recapText)) return true;
  try { return parseJson(extractJsonObject(recapText))?.format === RECAP_FORMAT; } catch { return false; }
}

async function unlockRecap(recapText, password, containerId) {
  let x;
  try { x = parseJson(extractJsonObject(recapText)); } catch { fail('unlock', UNLOCK); }
  if (x?.format !== RECAP_FORMAT || x.version !== 2 || x.protection !== PRIVATE_PROTECTION) fail('unlock', UNLOCK);
  if (containerId && x.containerId !== containerId) fail('recapMismatch', 'This recovery document belongs to another Core Lock vault');
  const p = checkArgon2(x.argon2);
  const salt = unb64(x.salt, 64); const nonce = unb64(x.nonce, 16); const ct = unb64(x.ciphertext, MAX_RECAP_BINARY);
  for (const candidate of tolerantPasswordCandidates(password)) {
    try {
      const key = await argon2AesKey(candidate, salt, p);
      const plain = await gcmDecrypt(key, nonce, ct, recapAad(x.containerId));
      try { return td.decode(plain); } finally { wipe(plain); }
    } catch { /* next form */ }
  }
  fail('recapPassword', 'Wrong recovery document password');
}

/**
 * Opens a Core Lock vault (version 1 with the plain document, version 2 with the protected one + password).
 * @returns {Promise<{bytes: Uint8Array, fileName: string, mimeType: string, meta: object, version: number}>}
 */
export async function coreLockDecrypt(bytes, recapText, recapPassword, options = {}) {
  const onProgress = typeof options.onProgress === 'function' ? options.onProgress : null;
  const u3 = toBytes(bytes);
  if (startsWith(u3, CL3_MAGIC)) return coreLockDecrypt3(u3, recapText, recapPassword, onProgress, options);
  const { version, header, headerBytes, body } = inspectCoreLock(bytes);
  if (version === 2 && readRecap3(recapText)) fail('recapMismatch', 'This recovery document belongs to another Core Lock vault');
  if (typeof recapText !== 'string' || recapText.length > MAX_RECAP_TEXT) fail('invalid', 'Invalid recovery document');
  let text = recapText;
  if (version === 2) text = await unlockRecap(text, recapPassword, header.containerId);
  else if (recapNeedsPassword(text)) fail('recapMismatch', 'This recovery document belongs to another Core Lock vault');
  try {
    const records = parseRecapLines(text);
    if (records.length !== header.layerCount + 1) throw new Error();
    const byIndex = new Map(records.map((r) => [r.index, r]));
    if (byIndex.size !== records.length) throw new Error();
    const aad = version === 2 ? headerBytes : undefined;
    let current = body.slice();
    const every = Math.max(1, Math.floor(header.layerCount / 100));
    for (let i = header.layerCount; i >= 1; i -= 1) {
      const r = byIndex.get(i);
      if (!r) throw new Error();
      if (r.algo === ALG_HYBRID && version === 2) {
        const key = { algorithm: ALG_HYBRID, keyId: r.keyId, secretKey: unb64(r.secretKey, 8192), x25519SecretKey: unb64(r.x25519SecretKey, 64) };
        try { current = (await decryptPostQuantum(current, key)).bytes; } finally { wipe(key.secretKey, key.x25519SecretKey); }
      } else if (r.algo === ALG_MLKEM768) {
        const key = { algorithm: ALG_MLKEM768, keyId: r.keyId, secretKey: unb64(r.secretKey, 8192) };
        try { current = (await decryptPostQuantum(current, key)).bytes; } finally { wipe(key.secretKey); }
      } else if (r.algo === 'AES-256-GCM') {
        current = await aesUnlayer(current, r, aad);
      } else throw new Error();
      if (onProgress && (i % every === 0 || i === 1)) onProgress(Math.round(((header.layerCount - i + 1) / header.layerCount) * 100));
    }
    const master = byIndex.get(0);
    if (!master || master.algo !== 'AES-256-GCM') throw new Error();
    current = await aesUnlayer(current, master, aad);
    if (current.length !== header.originalSize) throw new Error();
    return { bytes: current, fileName: header.fileName || 'file', mimeType: header.mimeType || 'application/octet-stream', meta: header, version };
  } catch (error) {
    if (error instanceof VaultError && error.code !== 'unlock') throw error;
    fail('unlock', UNLOCK);
  }
}

// ------------------------------------------------------------------------------------------------ detection

/**
 * Recognises any Vault Semplice file from its bytes.
 * @returns {{kind: 'password'|'legacy-text'|'post-quantum'|'core-lock'|'public-key'|'private-key'|'core-recap'|'unknown', version: number}}
 */
export function detect(bytes) {
  const u = vaultBytes(bytes);
  if (u.length >= PW4_HEAD + 16 + 4 && startsWith(u, PW4_MAGIC)) return { kind: 'password', version: 4 };
  if (u.length >= 12 && startsWith(u, PQ4_MAGIC)) return { kind: 'post-quantum', version: 4 };
  if (u.length >= 25 && startsWith(u, CL3_MAGIC)) return { kind: 'core-lock', version: 3 };
  if (u.length >= 12 && startsWith(u, PQ3_MAGIC)) return { kind: 'post-quantum', version: 3 };
  if (u.length >= 12 && startsWith(u, PQ2_MAGIC)) return { kind: 'post-quantum', version: 2 };
  if (u.length >= 13 && startsWith(u, CL2_MAGIC)) return { kind: 'core-lock', version: 2 };
  if (u.length >= 13 && startsWith(u, CL1_MAGIC)) return { kind: 'core-lock', version: 1 };
  let x;
  try { x = parseJson(u); } catch {
    try {
      const head = td.decode(u.subarray(0, 600));
      if (head.includes(RECAP3_BEGIN)) return { kind: 'core-recap', version: 3 };
      if (head.includes('CORE LOCK')) return { kind: 'core-recap', version: 1 };
    } catch { /* binary */ }
    return { kind: 'unknown', version: 0 };
  }
  if (x?.format === PASSWORD_FORMAT_V3) return { kind: 'password', version: 3 };
  if (x?.format === PASSWORD_FORMAT_V2 && [1,2].includes(Number(x.version))) return { kind: 'password', version: Number(x.version) };
  if (x?.format === LEGACY_TEXT_FORMAT) return { kind: 'legacy-text', version: 1 };
  if (x?.format === PUBLIC_FORMAT) return { kind: 'public-key', version: Number(x.version) || 1 };
  if (x?.format === PRIVATE_FORMAT) return { kind: 'private-key', version: Number(x.version) || 1 };
  if (x?.format === RECAP_FORMAT) return { kind: 'core-recap', version: 2 };
  return { kind: 'unknown', version: 0 };
}

/**
 * One entry point to open anything: password, post-quantum or Core Lock.
 * @param {{password?: string, privateKeyText?: string, keyPassword?: string, recapText?: string, recapPassword?: string, usedOpens?: number, onProgress?: Function}} secrets
 */
export async function openAny(bytes, secrets = {}) {
  bytes = vaultBytes(bytes);
  const { kind } = detect(bytes);
  if (kind === 'password' || kind === 'legacy-text') {
    const r = await decryptPasswordVault(bytes, secrets.password, { usedOpens: secrets.usedOpens, usedOpensById: secrets.usedOpensById, now: secrets.now });
    return { ...r, fileName: r.meta.fileName || 'file', mimeType: r.meta.mimeType || 'application/octet-stream' };
  }
  if (kind === 'post-quantum') {
    const r = await openPostQuantum(bytes, secrets.privateKeyText, secrets.keyPassword ?? secrets.password, { allowLegacyPasswordForms: secrets.allowLegacyPasswordForms });
    return { ...r, kind, fileName: r.meta.fileName || 'file', mimeType: r.meta.mimeType || 'application/octet-stream' };
  }
  if (kind === 'core-lock') {
    const r = await coreLockDecrypt(bytes, secrets.recapText, secrets.recapPassword ?? secrets.password, { onProgress: secrets.onProgress, allowLegacyPasswordForms: secrets.allowLegacyPasswordForms });
    return { ...r, kind };
  }
  fail('unsupported', 'Unsupported vault format');
}

export const VaultEngine = {
  ENGINE_VERSION, SECURITY_LEVELS, DEFAULT_LEVEL, ALG_HYBRID, ALG_MLKEM768, VaultError,
  normalizeLevel, normalizePassword,
  encryptPasswordVault, encryptPasswordVaultWithMeta, encryptPasswordVaultV3, encryptPasswordVaultV2, decryptPasswordVault, inspectPasswordVault, withOpenCount,
  padme, dearmor, isSealedVault,
  generateKeyPair, exportPublicKey, importPublicKey, protectPrivateKey, unlockPrivateKey, inspectPrivateKey, createKeyFiles, extractJsonObject,
  encryptPostQuantum, encryptForPublicKey, decryptPostQuantum, openPostQuantum, inspectPostQuantum, isPostQuantumVault,
  coreLockEncrypt, coreLockEncryptV2, coreLockDecrypt, inspectCoreLock, isCoreLockVault, recapNeedsPassword,
  detect, openAny, wipe,
};
