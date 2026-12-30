// Runs the app in its self-test mode (see src/main/selftest.mjs). node test/selftest.mjs [path of the packaged app]
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
const out = fs.mkdtempSync(path.join(os.tmpdir(), 'vault-safe-selftest-'));
if (!process.argv[2]) await import('../dev-name.mjs');
const exe = process.argv[2] || (await import('electron')).default;
const args = [...(process.argv[2] ? [] : ['.']), `--selftest=${out}`, ...process.argv.slice(3)];
const p = spawn(exe, args, { stdio: 'inherit' }); const stop = setTimeout(() => p.kill(), 240000);
p.on('exit', () => { clearTimeout(stop); let r = 'no result'; try { r = fs.readFileSync(path.join(out, 'result.txt'), 'utf8'); } catch { /* did not start */ } console.log(out); if (!r.startsWith('PASS')) { console.log(r); process.exit(1); } });
