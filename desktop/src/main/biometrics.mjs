// Windows Hello and Touch ID. Both release a key, not a yes/no: without the check the copy of the master key stays shut.
//   Windows  a small module of the app (native/hello) asks Windows Hello to sign a random challenge with an RSA key kept by the TPM.
//            PKCS#1 v1.5 signatures of the same challenge are always the same: HKDF of the signature = the key.
//   macOS    a small helper keeps a P-256 key in the Secure Enclave, usable only after Touch ID with the fingerprints
//            enrolled at that moment. ECDH with a throwaway public key + HKDF = the key.
import { execFile } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { SafeError, random, b64, unb64, hkdf, wipe } from '../core/util.mjs';

const INFO = { hello: 'VSSAFE hello v1', touchid: 'VSSAFE touchid v1' };

export function biometrics({ helperDir, platform = process.platform }) {
  const kind = platform === 'win32' ? 'hello' : platform === 'darwin' ? 'touchid' : null;
  const file = kind && path.join(helperDir, kind === 'hello' ? 'hello.node' : 'vault-safe-touchid');
  let module = null;
  const load = () => { if (!module) { const m = { exports: {} }; process.dlopen(m, file); module = m.exports; } return module; };
  /** Module and helper answer with one line: "ok a b c" or "error code". */
  const run = (args, timeout = 120000) => new Promise((resolve, reject) => {
    if (!file || !fs.existsSync(file)) { reject(new SafeError('bioUnavailable')); return; }
    const answered = (line) => {
      const [status, ...rest] = String(line || '').trim().split(/\s+/);
      if (status === 'ok') resolve(rest);
      else reject(new SafeError(status === 'error' && ['cancelled', 'changed', 'busy'].includes(rest[0]) ? `bio${rest[0][0].toUpperCase()}${rest[0].slice(1)}` : 'bioUnavailable'));
    };
    if (kind === 'hello') { try { load().run(args).then(answered, () => answered('')); } catch { answered(''); } } else execFile(file, args, { timeout, maxBuffer: 65536 }, (err, stdout) => answered(stdout));
  });
  const keyName = (safeId) => `VaultSafe-${safeId}`;

  const hello = {
    async enable(safeId, reason) {
      const [spki] = await run(['create', keyName(safeId)]);
      const challenge = random(32);
      const sig = unb64((await run(['sign', keyName(safeId), b64(challenge)]))[0], 2048);
      const key = crypto.createPublicKey({ key: unb64(spki, 4096), format: 'der', type: 'spki' });
      // only a deterministic signature can give back the same key tomorrow
      if (!crypto.verify('sha256', challenge, { key, padding: crypto.constants.RSA_PKCS1_PADDING }, sig)) throw new SafeError('bioUnavailable');
      const kek = hkdf(sig, challenge, INFO.hello); wipe(sig);
      return { kek, info: { type: 'hello', challenge: b64(challenge) } };
    },
    async open(safeId, info, reason) {
      const challenge = unb64(info.challenge, 64);
      const sig = unb64((await run(['sign', keyName(safeId), b64(challenge)]))[0], 2048);
      const kek = hkdf(sig, challenge, INFO.hello); wipe(sig); return kek;
    },
    disable: (safeId) => run(['delete', keyName(safeId)], 15000),
  };
  const touchid = {
    async enable(safeId, reason) {
      const [key, peer] = await run(['create']);
      const info = { type: 'touchid', key, peer };
      return { kek: await touchid.open(safeId, info, reason), info };
    },
    async open(safeId, info, reason) {
      const secret = unb64((await run(['open', b64(unb64(info.key, 4096)), b64(unb64(info.peer, 256)), reason]))[0], 64);
      const kek = hkdf(secret, Buffer.from(safeId, 'hex'), INFO.touchid); wipe(secret); return kek;
    },
    disable: async () => {}, // the key exists only as the sealed text in the keyring
  };
  const impl = kind === 'hello' ? hello : touchid;
  let cached = null;
  return {
    kind,
    async available(fresh = false) {
      if (!kind) return false;
      if (cached === null || fresh) cached = await run(['check'], 15000).then(() => true, () => false);
      return cached;
    },
    enable: (safeId, reason) => impl.enable(safeId, reason),
    open: (safeId, info, reason) => { if (!kind || info?.type !== kind) throw new SafeError('bioUnavailable'); return impl.open(safeId, info, reason); },
    disable: (safeId) => (kind ? impl.disable(safeId).catch(() => {}) : undefined),
  };
}
