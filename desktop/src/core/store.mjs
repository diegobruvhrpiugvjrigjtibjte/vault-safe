// The safe on disk: keyring.json, index.bin, items/<id>.vss, thumbs/<id>.vss (../FORMAT.md). Same layout as SafeStore.java.
import fs from 'node:fs';
import path from 'node:path';
import { Keyring } from './keyring.mjs';
import { SafeReader, writeSafeFile } from './safefile.mjs';
import { SafeError, random, wipe, hkdf, seal, open, writeAtomic, rename, mutex } from './util.mjs';

const INDEX_AAD = Buffer.from('VSSAFE-INDEX-1', 'ascii');
export const ID = /^[0-9a-f]{32}$/;
export const NOTE_MIME = 'text/x-vault-safe-note';
const KINDS = ['photo', 'video', 'audio', 'doc', 'note', 'other'];

export class SafeStore {
  constructor(dir, tools) { this.dir = dir; this.tools = tools; this.master = null; this.items = []; this.keyring = null; this.turn = mutex(); }
  path(...p) { return path.join(this.dir, ...p); }
  itemFile(id) { return this.path('items', `${id}.vss`); }
  thumbFile(id) { return this.path('thumbs', `${id}.vss`); }
  exists() { return fs.existsSync(this.path('keyring.json')); }
  async loadKeyring() { this.keyring = await Keyring.load(this.path('keyring.json'), this.tools); return this.keyring; }
  saveKeyring() { return this.turn(() => this.keyring.save(this.path('keyring.json'))); }
  async #folders() { for (const d of ['items', 'thumbs']) await fs.promises.mkdir(this.path(d), { recursive: true, mode: 0o700 }); }

  async create(password) {
    if (this.exists()) throw new SafeError('invalid', 'A safe already exists.');
    const { keyring, master } = await Keyring.create(password, this.tools);
    await this.#folders();
    this.keyring = keyring; this.master = master; this.items = [];
    await this.saveIndex(); await this.saveKeyring();
  }
  get isOpen() { return this.master !== null; }
  async open(master) {
    this.master = Buffer.from(master);
    try { await this.#folders(); await this.#loadIndex(); } catch (e) { this.lock(); throw e; }
  }
  lock() { wipe(this.master); this.master = null; this.items = []; }

  #need() { if (!this.master) throw new SafeError('locked', 'The safe is locked.'); return this.master; }
  #indexKey() { return hkdf(this.#need(), Buffer.alloc(32), 'VSSAFE index key v1'); }
  #key(id, what) { return hkdf(this.#need(), Buffer.from(id, 'hex'), `VSSAFE ${what} key v1`); }

  // ------------------------------------------------------------------ index
  async #loadIndex() {
    this.items = []; let good = false; const key = this.#indexKey();
    try {
      const raw = await fs.promises.readFile(this.path('index.bin'));
      const o = JSON.parse(open(key, raw.subarray(0, 12), INDEX_AAD, raw.subarray(12)).toString('utf8'));
      const here = new Set(await fs.promises.readdir(this.path('items')));
      for (const x of o.items || []) { const it = fromJson(x); if (it && here.has(`${it.id}.vss`)) this.items.push(it); }
      good = true;
    } catch { this.items = []; } finally { wipe(key); }
    const added = await this.#adoptOrphans();
    if (!good || added) await this.saveIndex();
  }

  /** Files without an index entry (index lost, or the computer stopped during an import): the details are sealed in each file. */
  async #adoptOrphans() {
    let added = 0; const known = new Set(this.items.map((i) => i.id));
    for (const name of await fs.promises.readdir(this.path('items'))) {
      const file = this.path('items', name);
      if (/\.(part|new)$/.test(name)) { await fs.promises.rm(file, { force: true }); continue; }
      const id = name.replace(/\.vss$/, '');
      if (!name.endsWith('.vss') || !ID.test(id) || known.has(id)) continue;
      const key = this.#key(id, 'item');
      try {
        const r = await SafeReader.open(file, key);
        try { const it = fromJson({ ...r.meta, id }); it.size = r.size; if (fs.existsSync(this.thumbFile(id))) it.thumb = true; this.items.push(it); added += 1; } finally { await r.close(); }
      } catch { /* not ours or damaged: left where it is */ } finally { wipe(key); }
    }
    return added;
  }

  saveIndex() {
    return this.turn(async () => {
      const key = this.#indexKey(); const nonce = random(12);
      try {
        const plain = Buffer.from(JSON.stringify({ format: 'vault-safe-index', version: 1, items: this.items }), 'utf8');
        await writeAtomic(this.path('index.bin'), Buffer.concat([nonce, seal(key, nonce, INDEX_AAD, plain)]));
      } finally { wipe(key); }
    });
  }

  // ------------------------------------------------------------------ items
  find(id) { return this.items.find((i) => i.id === id); }
  get(id) { this.#need(); const it = this.find(id); if (!it) throw new SafeError('gone', 'Item not found.'); return it; }

  /** source: Buffer or async iterable. save: false during long imports (the index is written now and then). */
  async add(source, { name, mime, details = {}, thumb = null, onProgress, save = true }) {
    this.#need(); const now = Date.now();
    const it = fromJson({ ...details, id: ID.test(details.id || '') && !this.find(details.id) ? details.id : random(16).toString('hex') });
    it.name = cleanName(name); it.mime = mime || guessMime(it.name); it.kind = kindOf(it.mime, it.name);
    it.added ||= now; it.modified ||= now; delete it.thumb;
    const key = this.#key(it.id, 'item'); const part = `${this.itemFile(it.id)}.part`;
    try { it.size = await writeSafeFile(source, part, key, fileMeta(it), onProgress); await rename(part, this.itemFile(it.id)); } finally { wipe(key); }
    if (thumb) await this.setThumb(it, thumb, false);
    this.#need(); this.items.push(it);
    if (save) await this.saveIndex();
    return it;
  }
  async setThumb(it, jpeg, save = true) {
    const key = this.#key(it.id, 'thumb'); const file = this.thumbFile(it.id); const tmp = `${file}.${random(4).toString('hex')}.part`;
    try { await writeSafeFile(jpeg, tmp, key, { format: 'vault-safe-thumb', mime: 'image/jpeg' }); await rename(tmp, file); it.thumb = true; } finally { wipe(key); }
    if (save) await this.saveIndex();
  }
  async #reader(id, file, what) { const key = this.#key(id, what); try { return await SafeReader.open(file, key); } finally { wipe(key); } }
  async reader(id) { this.get(id); return this.#reader(id, this.itemFile(id), 'item'); }
  async thumbReader(id) { this.get(id); return this.#reader(id, this.thumbFile(id), 'thumb'); }
  async read(id, max) { const r = await this.reader(id); try { return await r.readAll(max); } finally { await r.close(); } }

  async replace(id, data) {
    const it = this.get(id); const modified = Date.now(); const key = this.#key(id, 'item');
    const tmp = `${this.itemFile(id)}.${random(4).toString('hex')}.new`;
    try { const size = await writeSafeFile(data, tmp, key, fileMeta({ ...it, modified })); await rename(tmp, this.itemFile(id)); it.size = size; it.modified = modified; } finally { wipe(key); }
    await this.saveIndex(); return it;
  }
  async remove(ids) {
    const gone = new Set(ids); this.items = this.items.filter((i) => !gone.has(i.id)); await this.saveIndex();
    for (const id of gone) if (ID.test(id)) for (const f of [this.itemFile(id), this.thumbFile(id)]) await fs.promises.rm(f, { force: true, maxRetries: 10, retryDelay: 50 });
  }
  async erase() {
    this.lock(); this.keyring = null;
    await this.turn(() => fs.promises.rm(this.dir, { recursive: true, force: true, maxRetries: 10, retryDelay: 100 }));
  }
}

const num = (v) => (Number.isFinite(v) && v > 0 ? Math.floor(v) : 0);
export function fromJson(o) {
  if (!o || typeof o !== 'object' || !ID.test(o.id)) return null;
  const name = cleanName(typeof o.name === 'string' ? o.name : 'file');
  const mime = typeof o.mime === 'string' ? o.mime : 'application/octet-stream';
  const it = { id: o.id, name, mime, kind: KINDS.includes(o.kind) ? o.kind : kindOf(mime, name), size: num(o.size), added: num(o.added), modified: num(o.modified) || num(o.added) };
  if (o.fav === true) it.fav = true;
  for (const k of ['w', 'h', 'dur']) if (num(o[k])) it[k] = num(o[k]);
  if (o.thumb === true) it.thumb = true;
  return it;
}
function fileMeta(it) { const { size, fav, thumb, ...o } = it; return { ...o, format: 'vault-safe-item' }; }

export function cleanName(name) {
  // eslint-disable-next-line no-control-regex
  let n = String(name ?? '').replace(/[\\/:*?"<>|\x00-\x1f\x7f-\x9f\u200e\u200f\u2028-\u202e\u2066-\u2069]/g, '_').trim();
  if (!n || n === '.' || n === '..') n = 'file';
  return n.length > 180 ? n.slice(0, 180) : n;
}
export function kindOf(mime, name) {
  const m = String(mime || '').toLowerCase(); const n = String(name || '').toLowerCase();
  if (m === NOTE_MIME) return 'note';
  for (const [p, k] of [['image/', 'photo'], ['video/', 'video'], ['audio/', 'audio']]) if (m.startsWith(p)) return k;
  if (m === 'application/pdf' || m.startsWith('text/') || /document|msword|spreadsheet|presentation|excel|powerpoint/.test(m)
    || /\.(pdf|txt|md|doc|docx|odt|xls|xlsx|ods|ppt|pptx|odp|rtf|csv|epub)$/.test(n)) return 'doc';
  return 'other';
}
const MIME = {
  jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', gif: 'image/gif', heic: 'image/heic', heif: 'image/heif', bmp: 'image/bmp', avif: 'image/avif', svg: 'image/svg+xml', tif: 'image/tiff', tiff: 'image/tiff',
  mp4: 'video/mp4', m4v: 'video/mp4', mov: 'video/quicktime', mkv: 'video/x-matroska', webm: 'video/webm', avi: 'video/x-msvideo', '3gp': 'video/3gpp',
  mp3: 'audio/mpeg', m4a: 'audio/mp4', aac: 'audio/aac', wav: 'audio/wav', ogg: 'audio/ogg', opus: 'audio/opus', flac: 'audio/flac',
  pdf: 'application/pdf', txt: 'text/plain', md: 'text/markdown', csv: 'text/csv', log: 'text/plain', json: 'application/json', zip: 'application/zip',
  docx: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
  xlsx: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
  pptx: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
};
export const guessMime = (name) => MIME[/\.([a-z0-9]+)$/i.exec(name || '')?.[1]?.toLowerCase()] || 'application/octet-stream';
