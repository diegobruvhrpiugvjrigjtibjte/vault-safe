// Small previews of photos and videos, made here and saved encrypted. One at a time, while nothing else is going on.
import { call, wait } from './kit.js';

let queue = []; let running = false; const tried = new Set();
export function stopThumbs() { queue = []; }
export function queueThumbs(list, done) { queue = list.filter((i) => !i.thumb && ['photo', 'video', 'audio'].includes(i.kind) && !tried.has(i.id) && !(i.kind === 'audio' && i.dur)); if (!running) run(done); }
async function run(done) {
  running = true;
  while (queue.length) { const it = queue.shift(); tried.add(it.id); try { const r = await make(it); if (r) done(await call('setThumb', it.id, r.bytes, r)); } catch { /* shown with an icon */ } await wait(10); }
  running = false;
}
const isHeic = (it) => /hei[cf]/i.test(it.mime) || /\.(heic|heif)$/i.test(it.name);
/** Photos of iPhones: the browser engine does not read HEIC, libheif does. Returns a canvas. */
export async function heic(it) {
  const { default: load } = await import('/heif.mjs'); const lib = load(); if (lib.ready) await lib.ready; const data = await (await fetch(`vsafe://app/i/${it.id}`)).arrayBuffer(); const image = new lib.HeifDecoder().decode(new Uint8Array(data))[0]; if (!image) throw new Error('heic');
  const c = document.createElement('canvas'); c.width = image.get_width(); c.height = image.get_height(); const g = c.getContext('2d'); const px = g.createImageData(c.width, c.height); await new Promise((ok, no) => { image.display(px, (r) => (r ? ok() : no(new Error('heic')))); }); g.putImageData(px, 0, 0); return c;
}
export { isHeic };

async function make(it) {
  if (it.kind === 'photo') {
    if (it.size > 150e6) return null; let src; let free = () => {};
    if (isHeic(it)) src = await heic(it); else { const b = await (await fetch(`vsafe://app/i/${it.id}`)).blob(); try { src = await createImageBitmap(b); free = () => src.close(); } catch { src = new Image(); src.src = `vsafe://app/i/${it.id}`; await src.decode(); } }
    const w = src.naturalWidth || src.width; const hh = src.naturalHeight || src.height; const r = await jpeg(src, w, hh); free(); return r;
  }
  const el = document.createElement(it.kind === 'audio' ? 'audio' : 'video'); el.muted = true; el.preload = 'auto'; el.src = `vsafe://app/i/${it.id}`; const event = (n) => new Promise((ok, no) => { el.addEventListener(n, ok, { once: true }); el.addEventListener('error', () => no(new Error(n)), { once: true }); setTimeout(() => no(new Error('slow')), 15000); });
  try {
    await event('loadedmetadata'); if (!Number.isFinite(el.duration)) { el.currentTime = 1e9; await event('durationchange').catch(() => {}); } const dur = Number.isFinite(el.duration) ? el.duration * 1000 : 0; if (it.kind === 'audio') return dur ? { dur } : null; if (!el.videoWidth) return null;
    const seek = event('seeked'); el.currentTime = Math.min(1, (dur || 0) / 3000); await seek; return { ...await jpeg(el, el.videoWidth, el.videoHeight), dur };
  } finally { el.removeAttribute('src'); el.load(); }
}
async function jpeg(src, w, hh) {
  const k = Math.min(1, 512 / Math.min(w, hh), 1600 / Math.max(w, hh)); const c = document.createElement('canvas'); c.width = Math.max(1, Math.round(w * k)); c.height = Math.max(1, Math.round(hh * k)); const g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height); g.imageSmoothingQuality = 'high'; g.drawImage(src, 0, 0, c.width, c.height);
  const b = await new Promise((r) => { c.toBlob(r, 'image/jpeg', 0.84); }); return { bytes: await b.arrayBuffer(), w, h: hh };
}
