// Vault Safe for Windows, macOS and Linux: main process. The keys live only here; the window gets decrypted pixels and
// text of what it is showing, through vsafe:// (serve.mjs) and the calls below.
import { app, BrowserWindow, Menu, dialog, ipcMain, nativeTheme, powerMonitor, protocol, safeStorage, session, shell } from 'electron';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { PassThrough } from 'node:stream';
import { startHeavy } from '../core/heavy-client.mjs';
import { SafeStore, NOTE_MIME, cleanName, guessMime } from '../core/store.mjs';
import { SafeError, freePath, writeAtomic, mutex, random } from '../core/util.mjs';
import { writeBackup, extractBackup, openExtracted, mergeBackup, adoptBackup } from '../core/backup.mjs';
import { biometrics } from './biometrics.mjs';
import { serve } from './serve.mjs';
import { selftest, picks } from './selftest.mjs';

const VERSION = __VERSION__; // set by build.mjs
const LINKS = { site: 'https://safe.vaultsemplice.com/', main: 'https://vaultsemplice.com/', help: 'https://vaultsemplice.com/download', code: 'https://github.com/diegobruvhrpiugvjrigjtibjte/vault-safe', privacy: 'https://safe.vaultsemplice.com/privacy/' };
const MB = 1024 * 1024; const VAULT_MAX = 200 * MB; const TEXT_MAX = 4 * MB;
const DEFAULTS = { lang: 'en', theme: 'system', autoLock: 5, lockScreen: true, lockMinimize: false, blockCapture: true, hidePattern: false, eraseAfter10: false, sort: 'new', snow: null, snowSeason: 0 };

const testDir = process.argv.map((a) => /^--selftest=(.+)$/.exec(a)?.[1]).find(Boolean);
if (app.isPackaged && process.argv.some((a) => /^--(remote-debugging|inspect|js-flags)/.test(a))) { app.exit(1); }

// The safe can be large: on Windows it stays in the local profile, never in the roaming one that companies copy around.
const dataDir = testDir ? path.join(path.resolve(testDir), 'profile') : process.platform === 'win32' ? path.join(process.env.LOCALAPPDATA || app.getPath('appData'), 'Vault Safe') : path.join(app.getPath('appData'), 'Vault Safe');
app.setPath('userData', dataDir);
app.setName('Vault Safe');
if (process.platform === 'win32') app.setAppUserModelId('com.vaultsemplice.safe.desktop');
// No connection to anywhere: not even the browser engine's own background ones.
for (const s of ['disable-background-networking', 'disable-component-update', 'disable-domain-reliability', 'no-pings', 'disable-breakpad']) app.commandLine.appendSwitch(s);
app.commandLine.appendSwitch('host-resolver-rules', 'MAP * ~NOTFOUND');
app.commandLine.appendSwitch('disable-features', 'SpareRendererForSitePerProcess,MediaRouter,OptimizationHints,HardwareMediaKeyHandling,MediaSessionService');
protocol.registerSchemesAsPrivileged([{ scheme: 'vsafe', privileges: { standard: true, secure: true, supportFetchAPI: true, stream: true } }]);

const settingsFile = path.join(dataDir, 'settings.json'); const tempDir = path.join(dataDir, 'temp');
let settings = { ...DEFAULTS };
let win = null; let server = null; let bio = null; let store = null; let openedBackup = null; let quitting = false;
let lastActivity = Date.now(); let dialogs = 0; let lockReason = null; let lockLater = false;
const jobs = new Map(); const tokens = new Map(); const recordings = new Map();
const oneAtATime = mutex();

if (!testDir && !app.requestSingleInstanceLock()) app.exit(0);

// ------------------------------------------------------------------ the key of this computer (PIN and pattern)
const testKey = testDir && !process.argv.includes('--real-key') ? random(32) : null; // the self-test runs also where nobody can unlock the keyring
function deviceKey() { // DPAPI on Windows, Keychain on macOS, the system keyring on Linux
  if (testKey) return true;
  if (process.platform === 'linux') return safeStorage.isEncryptionAvailable() && !['basic_text', 'unknown'].includes(safeStorage.getSelectedStorageBackend());
  return safeStorage.isEncryptionAvailable();
}
const binder = {
  seal: async (data) => { if (testKey) return Buffer.concat([Buffer.from('test'), data]); if (!deviceKey()) throw new SafeError('noDevice'); return safeStorage.encryptString(data.toString('base64')); },
  open: async (data) => (testKey ? data.subarray(4) : Buffer.from(safeStorage.decryptString(data), 'base64')),
};

// ------------------------------------------------------------------ settings
const t = (en, it) => (settings.lang === 'it' ? it : en);
async function loadSettings() {
  let first = true;
  try { const o = JSON.parse(await fs.promises.readFile(settingsFile, 'utf8')); first = false; for (const k of Object.keys(DEFAULTS)) if (o[k] !== undefined && (DEFAULTS[k] === null || typeof o[k] === typeof DEFAULTS[k])) settings[k] = o[k]; } catch { /* defaults */ }
  return first;
}
const saveSettings = () => writeAtomic(settingsFile, JSON.stringify(settings, null, 2));
const colors = () => (nativeTheme.shouldUseDarkColors ? { bg: '#0B0D17', symbol: '#F1F5F9' } : { bg: '#F4F5FB', symbol: '#0F172A' });
function applyLook() {
  nativeTheme.themeSource = settings.theme;
  if (!win) return;
  const c = colors(); win.setBackgroundColor(c.bg);
  if (process.platform !== 'darwin') try { win.setTitleBarOverlay({ color: c.bg, symbolColor: c.symbol, height: 40 }); } catch { /* window manager without support */ }
  win.setContentProtection(settings.blockCapture && !testDir);
}

// ------------------------------------------------------------------ helpers
const send = (name, data) => { if (win && !win.isDestroyed()) win.webContents.send('event', name, data); };
const publicItem = (i) => ({ ...i });
const open = () => { if (!store.isOpen) throw new SafeError('locked'); return store; };
/** Shows a system window without the "lock at once" setting taking it for a person who left. */
async function ask(fn) { dialogs += 1; try { return await fn(); } finally { dialogs -= 1; touch(); if (lockLater) { lockLater = false; if (win && !win.isFocused()) setTimeout(blurred, 400); } } }
const choose = async (options) => (testDir ? picks.shift() ?? null : ask(() => dialog.showOpenDialog(win, options)).then((r) => (r.canceled ? null : r.filePaths)));
const saveAs = async (options) => (testDir ? picks.shift() ?? null : ask(() => dialog.showSaveDialog(win, options)).then((r) => (r.canceled ? null : r.filePath)));
const downloads = (name) => path.join(app.getPath('documents'), name);
const newToken = (data) => { const k = crypto.randomUUID(); tokens.set(k, data); return k; };
const useToken = (k, type) => { const d = tokens.get(k); if (!d || d.type !== type) throw new SafeError('gone'); return d; };
function touch() { lastActivity = Date.now(); }

/** A long job with a progress bar and a cancel button. fn({ progress(0..1, name), check() }) */
async function job(title, fn) {
  const id = crypto.randomUUID(); const j = { cancelled: false }; jobs.set(id, j); let last = 0;
  const check = () => { if (j.cancelled) throw new SafeError('cancelled'); };
  send('job', { id, title, value: 0 });
  try { return await fn({ check, progress: (value, name) => { check(); touch(); const now = Date.now(); if (now - last > 60) { last = now; send('job', { id, title, value, name }); } } }); } finally { jobs.delete(id); send('job', { id, end: true }); }
}

async function wipeTemp() { await fs.promises.rm(tempDir, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 }).catch(() => {}); }
/** Closes the safe. The window is loaded again, so nothing of what it was showing stays in it. */
async function lock(reason) {
  if (!store.isOpen || lockReason) return;
  lockReason = reason || 'manual';
  try {
    if (win && !win.isDestroyed()) { // a note being written is saved first
      await Promise.race([win.webContents.executeJavaScript('window.__flush ? window.__flush() : null').catch(() => {}), new Promise((r) => { setTimeout(r, 4000); })]);
    }
    for (const j of jobs.values()) j.cancelled = true;
    for (const r of recordings.values()) r.stream.destroy(new SafeError('cancelled'));
    recordings.clear(); tokens.clear(); server.closeAll(); store.lock();
    if (openedBackup) { openedBackup.lock(); openedBackup = null; }
    await wipeTemp(); await fs.promises.rm(path.join(dataDir, 'restore'), { recursive: true, force: true }).catch(() => {});
  } finally { lockReason = null; }
  if (win && !win.isDestroyed() && !quitting) win.webContents.reload();
}
function blurred() { if (!store.isOpen || settings.autoLock !== 0) return; if (dialogs || jobs.size || recordings.size) { lockLater = true; return; } if (win && !win.isFocused()) lock('left'); }
setInterval(() => { if (store?.isOpen && settings.autoLock > 0 && !dialogs && !jobs.size && Date.now() - lastActivity > settings.autoLock * 60000) lock('idle'); }, 3000).unref();

// ------------------------------------------------------------------ unlocking
function gate() {
  const k = store.keyring; const now = Date.now();
  if (k.lockUntil > now) { const wait = Math.min(3600000, k.lockUntil - now); throw Object.assign(new SafeError('wait'), { data: { wait } }); }
}
async function unlocked(master) { try { await store.open(master); } finally { master.fill(0); } await store.saveKeyring(); touch(); }
async function wrong(e, method) {
  const k = store.keyring; await store.saveKeyring();
  if (method === 'pw' && settings.eraseAfter10 && k.json.log.length >= 10 && k.json.log.slice(-10).every((x) => x.m === 'pw') && k.fails >= 10) { await eraseAll(); throw new SafeError('erased'); }
  throw Object.assign(e, { data: { left: method === 'pw' ? null : k.attemptsLeft(method), wait: Math.max(0, k.lockUntil - Date.now()) } });
}
async function eraseAll() {
  const id = store.keyring?.safeId; const had = store.keyring?.has('bio');
  server.closeAll(); await store.erase(); if (had) await bio.disable(id);
  settings = { ...DEFAULTS, lang: settings.lang, theme: settings.theme }; await saveSettings(); await wipeTemp();
}
const bioReason = () => t('open your safe', 'aprire la cassaforte');

async function state() {
  const s = { exists: store.exists(), open: store.isOpen, damaged: false, methods: {}, lockUntil: 0, settings, platform: process.platform, version: VERSION, bioKind: bio.kind, test: Boolean(testDir), pendingBackup: Boolean(pendingBackup) };
  if (s.exists && !store.keyring) try { await store.loadKeyring(); } catch { s.damaged = true; }
  if (s.exists && !s.damaged) { const k = store.keyring; for (const m of ['pin', 'pat', 'bio']) if (k.has(m)) s.methods[m] = m === 'bio' ? true : { left: k.attemptsLeft(m), length: k.json[m].length || 0 }; s.lockUntil = Math.min(k.lockUntil, Date.now() + 3600000); }
  if (s.methods.bio && store.keyring.json.bio.type !== bio.kind) delete s.methods.bio;
  if (s.open) { const seen = store.keyring.json.logSeen || 0; s.news = (store.keyring.json.log || []).filter((x) => x.t > seen); }
  return s;
}

// ------------------------------------------------------------------ importing
const SKIP = new Set(['.ds_store', 'thumbs.db', 'desktop.ini']);
async function expand(paths) {
  const out = [];
  const visit = async (p, depth) => {
    const st = await fs.promises.lstat(p).catch(() => null); if (!st || out.length >= 20000) return;
    if (st.isFile() && !SKIP.has(path.basename(p).toLowerCase())) out.push({ path: p, size: st.size, mtime: st.mtimeMs });
    else if (st.isDirectory() && depth < 20 && !path.resolve(p).startsWith(dataDir)) for (const n of (await fs.promises.readdir(p).catch(() => [])).sort()) await visit(path.join(p, n), depth + 1);
  };
  for (const p of paths) await visit(p, 0);
  return out;
}
async function importPaths(paths) {
  open(); const files = await expand(paths); if (!files.length) return null;
  const total = files.reduce((n, f) => n + f.size, 0) || 1; const added = []; const failed = []; let before = 0;
  return job('encrypting', async ({ progress, check }) => {
    try {
      for (const f of files) {
        const name = path.basename(f.path); progress(before / total, name);
        const hash = crypto.createHash('sha256');
        async function* source() { for await (const b of fs.createReadStream(f.path, { highWaterMark: 512 * 1024 })) { hash.update(b); yield b; } }
        try {
          const it = await open().add(source(), { name, details: { modified: Math.round(f.mtime) }, save: false, onProgress: (n) => progress((before + n) / total, name) });
          added.push({ ...f, id: it.id, hash: hash.digest('hex') }); send('added', publicItem(it));
        } catch (e) { check(); if (e.code === 'cancelled' || e.code === 'locked') throw e; failed.push({ name, code: e.code }); if (e.code === 'ENOSPC') break; }
        before += f.size; if (added.length % 25 === 0 && store.isOpen) await store.saveIndex();
      }
    } catch (e) { if (e.code !== 'cancelled') throw e; } finally { if (store.isOpen) await store.saveIndex(); }
    return { count: added.length, failed, token: added.length ? newToken({ type: 'import', files: added }) : null };
  });
}
/** Only after reading back the encrypted copy and finding exactly the same content, and only if the file did not change since. */
async function deleteOriginals(token) {
  const { files } = useToken(token, 'import'); tokens.delete(token); let deleted = 0;
  return job('checking', async ({ progress }) => {
    for (const [i, f] of files.entries()) {
      progress(i / files.length, path.basename(f.path));
      try {
        const st = await fs.promises.lstat(f.path); if (!st.isFile() || st.size !== f.size || st.mtimeMs !== f.mtime) continue;
        const r = await store.reader(f.id); const hash = crypto.createHash('sha256');
        try { for await (const b of r.stream()) hash.update(b); if (!r.size) await r.block(0); } finally { await r.close(); }
        if (hash.digest('hex') !== f.hash) continue;
        await fs.promises.unlink(f.path); deleted += 1;
      } catch { /* that one stays where it is */ }
    }
    return { deleted, total: files.length };
  });
}

// ------------------------------------------------------------------ what the window can ask for
const RISKY = /\.(exe|com|scr|pif|msi|msix|appx|bat|cmd|ps1|vbs|vbe|js|jse|wsf|wsh|hta|cpl|jar|lnk|url|reg|scf|inf|app|command|tool|pkg|dmg|sh|bash|run|desktop|appimage|deb|rpm|py|rb|pl|htm|html|xhtml|svg|chm|iso|img|vhd|vhdx|docm|xlsm|pptm|terminal|workflow|fileloc|webloc|settingcontent-ms|library-ms|search-ms|application|appref-ms)$/i;
let pendingBackup = null;
const calls = {
  state,
  async create(password) { await store.create(password); touch(); return state(); },
  async unlock(method, secret) {
    return oneAtATime(async () => {
      if (store.isOpen) return state(); gate();
      let master; try { master = method === 'pw' ? await store.keyring.openPassword(secret) : await store.keyring.openSecret(method, secret); } catch (e) { if (['auth', 'lockedOut'].includes(e.code)) await wrong(e, method); throw e; }
      await unlocked(master); return state();
    });
  },
  async unlockBio() {
    return oneAtATime(async () => {
      if (store.isOpen) return state(); gate(); const k = store.keyring; if (!k.has('bio')) throw new SafeError('bioUnavailable');
      let kek; try { kek = await ask(() => bio.open(k.safeId, k.json.bio, bioReason())); const master = k.openBio(kek); await unlocked(master); } catch (e) {
        if (e.code === 'bioChanged' || e.code === 'auth') { k.remove('bio'); await store.saveKeyring(); throw new SafeError('bioChanged'); } throw e;
      } finally { kek?.fill(0); }
      return state();
    });
  },
  lock: () => lock('manual'),
  async setSecret(method, secret) { const s = open(); await s.keyring.setSecret(method, s.master, secret); await s.saveKeyring(); return state(); },
  async removeMethod(method) { const s = open(); if (method === 'bio') await bio.disable(s.keyring.safeId); s.keyring.remove(method); await s.saveKeyring(); return state(); },
  async quickOptions() { return { device: deviceKey(), bio: await bio.available(true), kind: bio.kind }; },
  async enableBio() {
    const s = open(); const { kek, info } = await ask(() => bio.enable(s.keyring.safeId, bioReason()));
    try { open(); s.keyring.setBio(s.master, kek, info); } finally { kek.fill(0); }
    await s.saveKeyring(); return state();
  },
  async changePassword(current, next) {
    return oneAtATime(async () => {
      const s = open(); gate(); let mk; try { mk = await s.keyring.openPassword(current); } catch (e) { if (e.code === 'auth') await wrong(e, 'pw'); throw e; }
      try { await s.keyring.setPassword(mk, next); } finally { mk.fill(0); } await s.saveKeyring();
    });
  },
  async set(changes) {
    for (const [k, v] of Object.entries(changes || {})) if (k in DEFAULTS && (DEFAULTS[k] === null ? v === null || typeof v === 'boolean' : typeof v === typeof DEFAULTS[k])) settings[k] = v;
    applyLook(); await saveSettings(); return settings;
  },
  log: () => [...(open().keyring.json.log || [])].reverse(),
  async clearLog() { const s = open(); delete s.keyring.json.log; await s.saveKeyring(); },
  async logSeen() { const s = open(); s.keyring.json.logSeen = Date.now(); await s.saveKeyring(); },

  items: () => open().items.map(publicItem),
  async pickImport(what) {
    const paths = await choose(what === 'folder' ? { properties: ['openDirectory'] } : { properties: ['openFile', 'multiSelections'], filters: what === 'media' ? [{ name: t('Photos and videos', 'Foto e video'), extensions: ['jpg', 'jpeg', 'png', 'webp', 'gif', 'heic', 'heif', 'avif', 'bmp', 'tif', 'tiff', 'mp4', 'mov', 'm4v', 'mkv', 'webm', 'avi', '3gp'] }, { name: t('All files', 'Tutti i file'), extensions: ['*'] }] : [] });
    return paths ? importPaths(paths) : null;
  },
  importPaths: (paths) => importPaths((Array.isArray(paths) ? paths : []).filter((p) => typeof p === 'string' && path.isAbsolute(p))),
  deleteOriginals,
  async addBytes(name, mime, bytes) { return publicItem(await open().add(Buffer.from(bytes), { name, mime })); },
  recordStart(name, mime) {
    const s = open(); const id = crypto.randomUUID(); const stream = new PassThrough({ highWaterMark: 8 * MB });
    const done = s.add(stream, { name, mime }); done.catch(() => {}); recordings.set(id, { stream, done }); return id;
  },
  async recordChunk(id, bytes) { const r = recordings.get(id); if (!r) throw new SafeError('gone'); touch(); if (!r.stream.write(Buffer.from(bytes))) await new Promise((res) => { r.stream.once('drain', res); r.stream.once('close', res); }); },
  async recordEnd(id, keep) { const r = recordings.get(id); if (!r) return null; recordings.delete(id); if (!keep) { r.stream.destroy(new SafeError('cancelled')); return null; } r.stream.end(); return publicItem(await r.done); },
  async setThumb(id, bytes, info) {
    const it = open().get(id); for (const k of ['w', 'h', 'dur']) if (Number.isFinite(info?.[k]) && info[k] > 0) it[k] = Math.round(info[k]);
    if (bytes?.byteLength && bytes.byteLength < 2 * MB) { server.forget(id); await store.setThumb(it, Buffer.from(bytes)); } else await store.saveIndex();
    return publicItem(it);
  },
  async text(id, max = TEXT_MAX) { const r = await open().reader(id); try { const parts = []; for await (const b of r.stream(0, Math.min(r.size, max, TEXT_MAX))) parts.push(b); return { text: Buffer.concat(parts).toString('utf8'), cut: r.size > Math.min(max, TEXT_MAX) }; } finally { await r.close(); } },
  async saveNote(id, title, text) {
    const data = Buffer.from(String(text), 'utf8'); if (data.length > TEXT_MAX) throw new SafeError('tooLarge');
    const name = cleanName(String(title).trim() || String(text).trim().split('\n')[0].slice(0, 60) || t('Note', 'Nota'));
    if (!id) return publicItem(await open().add(data, { name, mime: NOTE_MIME }));
    const it = open().get(id); server.forget(id); it.name = name; return publicItem(await store.replace(id, data));
  },
  async rename(id, name) { const it = open().get(id); it.name = cleanName(name); await store.saveIndex(); return publicItem(it); },
  async favorite(ids, on) { for (const id of ids) { const it = open().get(id); if (on) it.fav = true; else delete it.fav; } await store.saveIndex(); },
  async remove(ids) { for (const id of ids) server.forget(id); await open().remove(ids); },

  // -------------------------------------------------------------- taking things out
  async saveCopies(ids) {
    const s = open(); const list = ids.map((id) => s.get(id)); if (!list.length) return null;
    const outName = (it) => (it.mime === NOTE_MIME && !/\.txt$/i.test(it.name) ? `${it.name}.txt` : it.name);
    let target = null; let folder = null;
    if (list.length === 1) target = await saveAs({ defaultPath: downloads(outName(list[0])) }); else folder = (await choose({ properties: ['openDirectory', 'createDirectory'] }))?.[0];
    if (!target && !folder) return null;
    return job('copies', async ({ progress }) => {
      const total = list.reduce((n, i) => n + i.size, 0) || 1; let done = 0;
      for (const it of list) {
        const file = target || freePath(path.join(folder, outName(it))); const tmp = `${file}.${random(4).toString('hex')}.part`; const r = await open().reader(it.id);
        try {
          const h = await fs.promises.open(tmp, 'wx'); try { for await (const b of r.stream()) { await h.writeFile(b); done += b.length; progress(done / total, it.name); } if (!r.size) await r.block(0); await h.sync(); } finally { await h.close(); }
          await fs.promises.rename(tmp, file);
        } catch (e) { await fs.promises.rm(tmp, { force: true }); throw e; } finally { await r.close(); }
      }
      return { count: list.length };
    });
  },
  async exportVault(id, password, level) {
    const it = open().get(id); if (it.size > VAULT_MAX) throw new SafeError('tooLarge'); const file = await saveAs({ defaultPath: downloads(`${it.name}.vault`), filters: [{ name: 'Vault Semplice', extensions: ['vault'] }] }); if (!file) return null;
    return job('encrypting', async ({ check }) => { const v = await heavy.run('vault', { bytes: Uint8Array.from(await open().read(id, VAULT_MAX)), name: it.name, mime: it.mime, password, level }); check(); await writeAtomic(file, v); return { name: path.basename(file) }; });
  },
  async exportForKey(id) {
    const it = open().get(id); if (it.size > VAULT_MAX) throw new SafeError('tooLarge');
    const key = await choose({ properties: ['openFile'], filters: [{ name: 'Vault Semplice', extensions: ['vspub'] }, { name: t('All files', 'Tutti i file'), extensions: ['*'] }] }); if (!key) return null;
    if ((await fs.promises.stat(key[0])).size > MB) throw new SafeError('notKey'); const publicKey = await fs.promises.readFile(key[0], 'utf8');
    const file = await saveAs({ defaultPath: downloads(`${it.name}.vault`), filters: [{ name: 'Vault Semplice', extensions: ['vault'] }] }); if (!file) return null;
    return job('encrypting', async ({ check }) => { let v; try { v = await heavy.run('forKey', { bytes: Uint8Array.from(await open().read(id, VAULT_MAX)), name: it.name, mime: it.mime, publicKey }); } catch { throw new SafeError('notKey'); } check(); await writeAtomic(file, v); return { name: path.basename(file) }; });
  },
  /** A temporary read-only copy, deleted when the safe locks. Programs and scripts are never started from here. */
  async openWith(id) {
    const it = open().get(id); let name = it.mime === NOTE_MIME ? `${it.name}.txt` : it.name; if (RISKY.test(name.replace(/[. ]+$/, '')) || !/\.[a-z0-9]{1,8}$/i.test(name)) throw new SafeError('risky');
    const dir = path.join(tempDir, crypto.randomUUID()); await fs.promises.mkdir(dir, { recursive: true, mode: 0o700 }); const file = path.join(dir, name);
    await job('preparing', async ({ progress }) => { const r = await open().reader(id); const h = await fs.promises.open(file, 'wx', 0o600); try { let n = 0; for await (const b of r.stream()) { await h.writeFile(b); n += b.length; progress(n / r.size, name); } } finally { await h.close(); await r.close(); } });
    await fs.promises.chmod(file, 0o400); if (testDir) return true;
    const error = await shell.openPath(file); if (error) throw new SafeError('noApp'); return true;
  },

  // -------------------------------------------------------------- .vault files
  async pickVault() {
    const p = await choose({ properties: ['openFile'], filters: [{ name: 'Vault Semplice (.vault)', extensions: ['vault'] }, { name: t('All files', 'Tutti i file'), extensions: ['*'] }] }); return p ? calls.readVault(p[0]) : null;
  },
  async readVault(file) {
    if ((await fs.promises.stat(file)).size > VAULT_MAX * 1.5) throw new SafeError('tooLarge'); const bytes = await fs.promises.readFile(file); const kind = await heavy.run('detect', { bytes: Uint8Array.from(bytes) }).catch(() => 'unknown');
    if (kind === 'core-lock') throw new SafeError('coreLock'); if (!['password', 'post-quantum'].includes(kind)) throw new SafeError('notVault');
    return { token: newToken({ type: 'vault', bytes, name: path.basename(file), kind }), name: path.basename(file), kind };
  },
  async pickKey() {
    const p = await choose({ properties: ['openFile'], filters: [{ name: 'Vault Semplice', extensions: ['vspriv'] }, { name: t('All files', 'Tutti i file'), extensions: ['*'] }] }); if (!p) return null;
    if ((await fs.promises.stat(p[0])).size > MB) throw new SafeError('notKey'); return { token: newToken({ type: 'key', text: await fs.promises.readFile(p[0], 'utf8') }), name: path.basename(p[0]) };
  },
  async openVault(token, password, keyToken) {
    const v = useToken(token, 'vault'); const bytes = Uint8Array.from(v.bytes); let r;
    try { r = v.kind === 'password' ? await heavy.run('openVault', { bytes, password }) : await heavy.run('openPq', { bytes, password, privateKey: useToken(keyToken, 'key').text }); } catch (e) { throw new SafeError(e.code === 'keyMismatch' ? 'keyMismatch' : e.code === 'expired' ? 'expired' : 'auth'); }
    const it = await open().add(Buffer.from(r.bytes.buffer, r.bytes.byteOffset, r.bytes.length), { name: r.name || v.name.replace(/\.vault$/i, ''), mime: r.mime && r.mime !== 'application/octet-stream' ? r.mime : guessMime(r.name) }); r.bytes.fill(0); tokens.delete(token); tokens.delete(keyToken); return publicItem(it);
  },

  // -------------------------------------------------------------- backups
  async backup() {
    open(); const d = new Date(); const day = `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    const file = await saveAs({ defaultPath: downloads(`Vault Safe ${day}.vsafe`), filters: [{ name: t('Vault Safe backup', 'Backup di Vault Safe'), extensions: ['vsafe'] }] }); if (!file) return null;
    return job('backup', async ({ progress }) => ({ count: await writeBackup(open(), file, progress) }));
  },
  async pickBackup() {
    let file = pendingBackup; pendingBackup = null;
    if (!file) file = (await choose({ properties: ['openFile'], filters: [{ name: t('Vault Safe backup', 'Backup di Vault Safe'), extensions: ['vsafe'] }, { name: t('All files', 'Tutti i file'), extensions: ['*'] }] }))?.[0]; if (!file) return null;
    return calls.readBackup(file);
  },
  async readBackup(file) { await job('reading', ({ progress }) => extractBackup(file, path.join(dataDir, 'restore'), progress)); return { name: path.basename(file) }; },
  async restore(password) {
    return oneAtATime(async () => {
      const dir = path.join(dataDir, 'restore'); const fresh = !store.exists(); if (!fresh) open(); await new Promise((r) => { setTimeout(r, 300); }); // slows down guessing
      const src = await openExtracted(dir, password, { kdf: heavy.kdf }); openedBackup = src;
      try {
        if (fresh) { const count = src.items.length; const master = Buffer.from(src.master); src.lock(); await adoptBackup(src, store.dir); await store.loadKeyring(); await unlocked(master); return { count, fresh: true }; }
        return await job('restoring', async ({ progress }) => ({ count: await mergeBackup(src, open(), progress), fresh: false }));
      } finally { src.lock(); openedBackup = null; await fs.promises.rm(dir, { recursive: true, force: true }).catch(() => {}); }
    });
  },
  cancelRestore: () => fs.promises.rm(path.join(dataDir, 'restore'), { recursive: true, force: true }),
  async erase(word) { if (word !== t('ERASE', 'CANCELLA')) throw new SafeError('input'); await eraseAll(); win.webContents.reload(); },

  cancel: (id) => { const j = jobs.get(id); if (j) j.cancelled = true; },
  active: touch,
  link: (name) => { if (LINKS[name]) shell.openExternal(LINKS[name]); },
};

ipcMain.handle('call', async (e, name, args) => {
  if (!win || e.sender !== win.webContents || e.senderFrame !== win.webContents.mainFrame || !Object.hasOwn(calls, name)) return { error: { code: 'invalid' } };
  try { return { value: await calls[name](...args) }; } catch (x) { if (testDir && !x.code) console.error(name, x); return { error: { code: typeof x?.code === 'string' ? x.code : 'other', data: x?.data } }; }
});

// ------------------------------------------------------------------ window
const isBackup = (a) => typeof a === 'string' && /\.vsafe$/i.test(a) && fs.existsSync(a);
function backupArrived(file) { pendingBackup = path.resolve(file); if (win) { if (win.isMinimized()) win.restore(); win.focus(); send('backup'); } }
app.on('open-file', (e, file) => { e.preventDefault(); if (isBackup(file)) backupArrived(file); });
app.on('second-instance', (_e, argv) => { if (win) { if (win.isMinimized()) win.restore(); win.focus(); } const f = argv.slice(1).find(isBackup); if (f) backupArrived(f); });
app.on('web-contents-created', (_e, c) => { c.setWindowOpenHandler(() => ({ action: 'deny' })); c.on('will-navigate', (e) => e.preventDefault()); c.on('will-attach-webview', (e) => e.preventDefault()); });

const heavy = startHeavy(path.join(__dirname, 'heavy.cjs'));

async function createWindow() {
  const ses = session.fromPartition('vault-safe', { cache: false }); // in memory: no cache, no history, no storage on the disk
  ses.protocol.handle('vsafe', (r) => server.handle(r));
  ses.webRequest.onBeforeRequest((d, cb) => cb({ cancel: !/^(vsafe:\/\/app\/|blob:vsafe:\/\/app\/|devtools:)/.test(d.url) }));
  const allowed = (wc, permission, origin) => wc === win?.webContents && permission === 'media' && /^vsafe:\/\/app/.test(origin || '');
  ses.setPermissionRequestHandler((wc, p, cb, d) => cb((allowed(wc, p, d.requestingUrl) || (p === 'clipboard-sanitized-write' && wc === win?.webContents)) && store.isOpen));
  ses.setPermissionCheckHandler((wc, p, origin) => p === 'clipboard-sanitized-write' || allowed(wc, p, origin));
  ses.on('will-download', (e) => e.preventDefault());
  const c = colors();
  win = new BrowserWindow({
    width: 1180, height: 800, minWidth: 420, minHeight: 600, show: false, backgroundColor: c.bg, title: 'Vault Safe', icon: process.platform === 'linux' ? path.join(__dirname, 'ui', 'icon.png') : undefined,
    titleBarStyle: process.platform === 'darwin' ? 'hiddenInset' : 'hidden', ...(process.platform === 'darwin' ? {} : { titleBarOverlay: { color: c.bg, symbolColor: c.symbol, height: 40 } }),
    webPreferences: { session: ses, preload: path.join(__dirname, 'preload.cjs'), contextIsolation: true, sandbox: true, nodeIntegration: false, spellcheck: false, devTools: !app.isPackaged, backgroundThrottling: !testDir, navigateOnDragDrop: false },
  });
  applyLook();
  win.once('ready-to-show', () => { if (testDir) win.showInactive(); else win.show(); });
  win.webContents.on('input-event', touch);
  win.on('blur', () => setTimeout(blurred, 250));
  win.on('minimize', () => { if (settings.lockMinimize) lock('minimized'); });
  win.on('close', (e) => { // the note being written is saved before the window goes away
    if (quitting || !store.isOpen) return;
    e.preventDefault(); quitting = true; lock('quit').finally(() => { quitting = false; if (win && !win.isDestroyed()) win.destroy(); });
  });
  win.on('closed', () => { win = null; });
  win.webContents.on('render-process-gone', () => { if (!quitting) lock('crash').then(() => { if (win && !win.isDestroyed()) win.webContents.reload(); }); });
  await win.loadURL('vsafe://app/');
}

app.whenReady().then(async () => {
  if (app.isPackaged && process.platform === 'darwin' && !testDir && app.runningUnderARM64Translation) console.warn('Running under Rosetta.');
  await fs.promises.mkdir(dataDir, { recursive: true, mode: 0o700 }); const first = await loadSettings();
  if (first && !testDir) await saveSettings();
  await wipeTemp(); await fs.promises.rm(path.join(dataDir, 'restore'), { recursive: true, force: true }).catch(() => {});
  store = new SafeStore(path.join(dataDir, 'safe'), { kdf: heavy.kdf, binder });
  bio = biometrics({ helperDir: app.isPackaged ? path.join(process.resourcesPath, 'native') : path.join(__dirname, '..', 'native', 'out', process.platform === 'win32' ? `win-${process.arch}` : 'mac') });
  server = serve({ uiDir: path.join(__dirname, 'ui'), store });
  nativeTheme.themeSource = settings.theme; nativeTheme.on('updated', applyLook);
  Menu.setApplicationMenu(process.platform === 'darwin' ? Menu.buildFromTemplate([
    { label: 'Vault Safe', submenu: [{ role: 'about' }, { type: 'separator' }, { label: t('Lock the safe', 'Blocca la cassaforte'), accelerator: 'Cmd+L', click: () => lock('manual') }, { type: 'separator' }, { role: 'hide' }, { role: 'hideOthers' }, { type: 'separator' }, { role: 'quit' }] },
    { role: 'editMenu' }, { label: t('Window', 'Finestra'), submenu: [{ role: 'minimize' }, { role: 'togglefullscreen' }] },
  ]) : null);
  for (const e of ['lock-screen', 'suspend']) powerMonitor.on(e, () => { if (settings.lockScreen) lock('screen'); });
  pendingBackup ||= process.argv.slice(1).filter((a) => !a.startsWith('--')).find(isBackup) || null;
  await createWindow();
  if (testDir) await selftest({ win, calls, store, dir: path.resolve(testDir), app, lock, version: VERSION, os });
}).catch((e) => { console.error(e); if (testDir) fs.writeFileSync(path.join(testDir, 'result.txt'), `FAIL start ${e?.stack || e}`); else dialog.showErrorBox('Vault Safe', String(e?.message || e)); app.exit(1); });

app.on('window-all-closed', () => app.quit());
app.on('before-quit', (e) => {
  if (quitting) return; quitting = true; e.preventDefault();
  Promise.resolve(store?.isOpen ? lock('quit') : wipeTemp()).catch(() => {}).finally(() => { heavy.stop(); app.quit(); });
});
