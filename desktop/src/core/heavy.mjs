// Slow work (Argon2id, .vault files) on its own thread, so the window never freezes.
import { parentPort } from 'node:worker_threads';
import { argon2id } from 'hash-wasm';
import * as E from './vault-engine.mjs';

const jobs = {
  kdf: ({ secret, salt, m, t, p }) => argon2id({ password: secret, salt, memorySize: m, iterations: t, parallelism: p, hashLength: 32, outputType: 'binary' }),
  detect: ({ bytes }) => E.detect(bytes).kind,
  vault: ({ bytes, name, mime, password, level }) => E.encryptPasswordVault(bytes, { name, type: mime }, password, { securityLevel: level }),
  forKey: ({ bytes, name, mime, publicKey }) => E.encryptForPublicKey(bytes, { fileName: name, mimeType: mime }, publicKey),
  openVault: async ({ bytes, password }) => { const r = await E.decryptPasswordVault(bytes, password, {}); return { bytes: r.bytes, name: r.meta.fileName, mime: r.meta.mimeType }; },
  openPq: async ({ bytes, privateKey, password }) => { const r = await E.openPostQuantum(bytes, privateKey, password); return { bytes: r.bytes, name: r.meta.fileName, mime: r.meta.mimeType }; },
};

parentPort.on('message', async ({ id, job, args }) => {
  try {
    let result = await jobs[job](args);
    if (typeof result === 'string' && job !== 'detect') result = new TextEncoder().encode(result);
    parentPort.postMessage({ id, result });
  } catch (e) {
    parentPort.postMessage({ id, error: { code: typeof e?.code === 'string' ? e.code : 'engine', message: String(e?.message || e) } });
  } finally {
    for (const k of ['secret', 'bytes']) if (args[k]?.fill) args[k].fill(0);
  }
});
