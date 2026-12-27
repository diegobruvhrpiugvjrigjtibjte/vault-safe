import { Worker } from 'node:worker_threads';
import { SafeError } from './util.mjs';

/** Runs the jobs of heavy.mjs. The thread starts at the first job and starts again if it ever stops. */
export function startHeavy(file) {
  let worker = null; let n = 0; const waiting = new Map();
  const fail = (e) => { for (const w of waiting.values()) w.reject(new SafeError('engine', String(e?.message || e))); waiting.clear(); worker = null; };
  const ensure = () => {
    if (worker) return worker;
    const w = new Worker(file); worker = w;
    w.on('message', ({ id, result, error }) => {
      const x = waiting.get(id); waiting.delete(id);
      if (error) x?.reject(new SafeError(error.code, error.message)); else x?.resolve(result);
    });
    w.on('error', (e) => { if (worker === w) fail(e); });
    w.on('exit', () => { if (worker === w) fail(new Error('worker stopped')); });
    return w;
  };
  const run = (job, args) => new Promise((resolve, reject) => { n += 1; waiting.set(n, { resolve, reject }); ensure().postMessage({ id: n, job, args }); });
  const kdf = async (secret, salt, { m, t, p }) => Buffer.from(await run('kdf', { secret: Uint8Array.from(secret), salt: Uint8Array.from(salt), m, t, p }));
  return { run, kdf, stop: () => worker?.terminate() };
}
