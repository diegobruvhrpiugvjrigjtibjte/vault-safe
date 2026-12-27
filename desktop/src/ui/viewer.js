// Photos, videos, music, PDF and text shown inside the safe, and the page of the notes.
import { app, L, call, h, icon, btn, iconBtn, toast, bytes, date, menuUnder, oops } from './kit.js';
import { items, changed, details, exportMenu, favorite, remove, rename, saveCopies, showHome, ext } from './home.js';
import { heic, isHeic } from './thumbs.js';

let current = null;
export function openViewer(it, list) {
  current?.(); let index = list.findIndex((i) => i.id === it.id); let stop = () => {}; const stage = h('div.stage'); const name = h('b'); const info = h('small'); const right = h('div.tools');
  const prev = iconBtn('back', L('Previous', 'Precedente'), () => go(-1), 'side-btn left'); const next = iconBtn('back', L('Next', 'Successivo'), () => go(1), 'side-btn right');
  const el = h('div.viewer', { role: 'dialog', 'aria-modal': 'true', 'aria-label': it.name }, h('div.view-bar', iconBtn('back', L('Back', 'Indietro'), close), h('div.view-name', name, info), right), stage, prev, next);
  function close() { stop(); current = null; removeEventListener('keydown', key, true); el.remove(); document.querySelector(`[data-id="${it.id}"]`)?.focus({ preventScroll: true }); }
  function go(d) { const n = index + d; if (n < 0 || n >= list.length) return; let k = n; while (list[k] && list[k].kind === 'note') k += d; if (list[k]) { index = k; show(); } }
  function key(e) {
    if (document.querySelector('.layer, .menu')) return; const media = stage.querySelector('video,audio'); if (e.key === 'Escape') { e.stopPropagation(); close(); } else if ((e.key === 'ArrowRight' || e.key === 'ArrowLeft') && !(media && (e.shiftKey || document.activeElement === media))) { e.preventDefault(); go(e.key === 'ArrowRight' ? 1 : -1); } else if (e.key === ' ' && media && document.activeElement?.tagName !== 'BUTTON') { e.preventDefault(); if (media.paused) media.play(); else media.pause(); } else if (e.key === 'Delete') del(); else return; e.stopPropagation();
  }
  async function del() { if (await remove([it.id])) { list = list.filter((i) => i.id !== it.id); if (!list.length) close(); else { index = Math.min(index, list.length - 1); show(); } } }
  function tools() {
    const fav = iconBtn(it.fav ? 'star' : 'star_border', it.fav ? L('Remove from favorites', 'Togli dai preferiti') : L('Add to favorites', 'Aggiungi ai preferiti'), async () => { await favorite([it.id], !it.fav); it = { ...it, fav: !it.fav }; tools(); }, it.fav ? 'gold' : '');
    right.replaceChildren(fav, iconBtn('share', L('Export', 'Esporta'), () => exportMenu(it)), iconBtn('delete', L('Delete', 'Elimina'), del), iconBtn('more', L('More', 'Altro'), (e) => menuUnder(e.currentTarget, [['edit', L('Rename', 'Rinomina'), async () => { it = await rename(it); name.textContent = it.name; }], ['export', L('Save a copy outside', 'Salva una copia fuori'), () => saveCopies([it.id])], ['info', L('Details', 'Dettagli'), () => details(it)]])));
  }
  async function show() {
    stop(); stop = () => {}; it = items.list.find((i) => i.id === list[index].id) || list[index]; name.textContent = it.name; info.textContent = [bytes(it.size), it.w && `${it.w} × ${it.h}`, list.length > 1 && `${index + 1} / ${list.length}`].filter(Boolean).join(' · '); tools(); prev.hidden = index === 0; next.hidden = index >= list.length - 1; el.dataset.kind = it.kind; stage.replaceChildren(h('div.loading'));
    const me = it.id; const alive = () => el.isConnected && it.id === me; const url = `vsafe://app/i/${it.id}`; const cannot = (text) => { if (alive()) stage.replaceChildren(noPreview(it, text)); };
    if (it.kind === 'photo') stop = await photo(stage, it, url, alive, cannot); else if (it.kind === 'video' || it.kind === 'audio') stop = media(stage, it, url, cannot); else if (it.mime === 'application/pdf' || /\.pdf$/i.test(it.name)) stop = pdf(stage, url, alive, cannot); else if (/^text\/|json|xml$|javascript/.test(it.mime) || /\.(txt|md|csv|log|json|xml|ini|yml|yaml|srt|css|js|py|java|c|h|cpp|sh|bat|ps1|sql|html?|toml|conf|pem|key|pub)$/i.test(it.name)) text(stage, it, alive, cannot); else cannot();
  }
  document.body.append(el); addEventListener('keydown', key, true); current = close; show(); el.querySelector('button').focus();
}
function noPreview(it, text) {
  return h('div.no-preview', icon(it.kind === 'other' ? 'file' : it.kind, 64), h('h2', ext(it.name)), h('p', text || L('Vault Safe shows photos, videos, music, PDF and text. For this file use another app: it gets a temporary copy that is deleted when the safe locks.', 'Vault Safe mostra foto, video, musica, PDF e testo. Per questo file usa un\'altra app: riceve una copia temporanea che viene cancellata quando la cassaforte si blocca.')), h('div.stack', btn(L('Open with another app', 'Apri con un\'altra app'), () => call('openWith', it.id).catch(oops), 'main', 'open'), btn(L('Save a copy outside', 'Salva una copia fuori'), () => saveCopies([it.id]), '', 'export')));
}

async function photo(stage, it, url, alive, cannot) {
  let blob = null; let img = h('img.big-photo', { alt: it.name, draggable: false });
  try { if (isHeic(it)) { const c = await heic(it); blob = URL.createObjectURL(await new Promise((r) => { c.toBlob(r, 'image/jpeg', 0.95); })); img.src = blob; } else img.src = url; await img.decode(); } catch { cannot(L('This image format cannot be shown here.', 'Questo formato di immagine non si può mostrare qui.')); return () => blob && URL.revokeObjectURL(blob); }
  if (!alive()) return () => {}; let z = 1; let x = 0; let y = 0; let drag = null; const max = () => Math.max(6, img.naturalWidth / Math.max(1, img.clientWidth) * 2);
  const put = () => { const bx = Math.max(0, (img.clientWidth * z - stage.clientWidth) / 2); const by = Math.max(0, (img.clientHeight * z - stage.clientHeight) / 2); x = Math.max(-bx, Math.min(bx, x)); y = Math.max(-by, Math.min(by, y)); img.style.transform = `translate(${x}px,${y}px) scale(${z})`; stage.classList.toggle('zoomed', z > 1.01); };
  const zoom = (k, cx = 0, cy = 0) => { const n = Math.max(1, Math.min(max(), z * k)); const q = n / z; x = cx - (cx - x) * q; y = cy - (cy - y) * q; z = n; put(); }; const point = (e) => { const b = stage.getBoundingClientRect(); return [e.clientX - b.left - b.width / 2, e.clientY - b.top - b.height / 2]; };
  stage.replaceChildren(img, h('div.zoom', iconBtn('zoom_out', L('Zoom out', 'Riduci'), () => zoom(1 / 1.5)), iconBtn('zoom_in', L('Zoom in', 'Ingrandisci'), () => zoom(1.5))));
  const wheel = (e) => { e.preventDefault(); zoom(Math.exp(-e.deltaY * (e.ctrlKey ? 0.01 : 0.0018)), ...point(e)); }; const down = (e) => { if (z > 1 && !e.button && e.target === img) { drag = [e.clientX - x, e.clientY - y]; img.setPointerCapture(e.pointerId); } }; const move = (e) => { if (drag) { x = e.clientX - drag[0]; y = e.clientY - drag[1]; put(); } }; const up = () => { drag = null; }; const dbl = (e) => { if (e.target !== img) return; if (z > 1.01) { z = 1; x = 0; y = 0; put(); } else zoom(2.5, ...point(e)); };
  const on = [['wheel', wheel], ['pointerdown', down], ['pointermove', move], ['pointerup', up], ['pointercancel', up], ['dblclick', dbl]]; for (const [n, f] of on) stage.addEventListener(n, f, { passive: false }); return () => { for (const [n, f] of on) stage.removeEventListener(n, f); stage.classList.remove('zoomed'); if (blob) URL.revokeObjectURL(blob); };
}
function media(stage, it, url, cannot) {
  const m = h(it.kind, { controls: true, autoplay: !app.state.test, src: url, controlsList: 'nodownload noremoteplayback noplaybackrate', disablePictureInPicture: true, disableRemotePlayback: true }); m.addEventListener('error', () => { if (m.getAttribute('src')) cannot(L('This file cannot be played here. Try "Open with another app".', 'Questo file non si può riprodurre qui. Prova "Apri con un\'altra app".')); }); m.addEventListener('contextmenu', (e) => e.preventDefault());
  stage.replaceChildren(it.kind === 'audio' ? h('div.player', h('span.disc', icon('audio', 64)), h('h2', it.name), m) : m); const alive = setInterval(() => { if (!m.paused) call('active').catch(() => {}); }, 15000); return () => { clearInterval(alive); m.pause(); m.removeAttribute('src'); m.load(); };
}
function pdf(stage, url, alive, cannot) {
  let doc = null; let task = null; let seen = null; let scale = 1; const pages = h('div.pages', { tabIndex: 0 }); let slots = []; const running = new Map();
  (async () => {
    try {
      const lib = await import('/pdf/pdf.min.mjs'); lib.GlobalWorkerOptions.workerSrc = '/pdf/pdf.worker.min.mjs'; if (!alive()) return;
      task = lib.getDocument({ url, isEvalSupported: false, enableXfa: false, cMapUrl: '/pdf/cmaps/', cMapPacked: true, standardFontDataUrl: '/pdf/standard_fonts/', wasmUrl: '/pdf/wasm/', iccUrl: '/pdf/iccs/', disableAutoFetch: true, disableStream: true, rangeChunkSize: 262144 }); doc = await task.promise; if (!alive()) return; const first = await doc.getPage(1); const v = first.getViewport({ scale: 1 }); const ratio = v.height / v.width;
      slots = Array.from({ length: doc.numPages }, (_, i) => { const e = h('div.sheet-page', { 'data-n': String(i + 1) }); e.style.aspectRatio = `1 / ${ratio}`; return e; }); pages.append(...slots); const count = h('span.page-count', `1 / ${doc.numPages}`); const size = () => { pages.style.setProperty('--page', `${Math.round(Math.min(860, stage.clientWidth - 48) * scale)}px`); for (const s of slots) { s.replaceChildren(); seen.unobserve(s); seen.observe(s); } };
      const render = async (s) => { const n = Number(s.dataset.n); if (s.firstChild || running.has(n)) return; running.set(n, 1); try { const p = await doc.getPage(n); const b = p.getViewport({ scale: 1 }); s.style.aspectRatio = `${b.width} / ${b.height}`; const w = s.clientWidth; const k = Math.min(devicePixelRatio || 1, 2) * w / b.width; const vp = p.getViewport({ scale: Math.min(k, Math.sqrt(3e7 / (b.width * b.height))) }); const c = document.createElement('canvas'); c.width = Math.floor(vp.width); c.height = Math.floor(vp.height); await p.render({ canvas: c, viewport: vp, annotationMode: 1 }).promise; if (s.isConnected) s.replaceChildren(c); p.cleanup(); } catch { /* the page stays white */ } finally { running.delete(n); } };
      seen = new IntersectionObserver((list) => { for (const e of list) if (e.isIntersecting) render(e.target); else if (!running.has(Number(e.target.dataset.n))) e.target.replaceChildren(); }, { root: pages, rootMargin: '900px 0px' }); pages.addEventListener('scroll', () => { const mid = pages.scrollTop + pages.clientHeight / 2; const i = slots.findIndex((s) => s.offsetTop + s.offsetHeight > mid); count.textContent = `${(i < 0 ? slots.length - 1 : i) + 1} / ${slots.length}`; }, { passive: true });
      stage.replaceChildren(pages, h('div.zoom', iconBtn('zoom_out', L('Zoom out', 'Riduci'), () => { scale = Math.max(0.4, scale / 1.25); size(); }), count, iconBtn('zoom_in', L('Zoom in', 'Ingrandisci'), () => { scale = Math.min(3, scale * 1.25); size(); }))); size(); pages.focus();
    } catch { cannot(L('This PDF cannot be shown here (it may be protected). Try "Open with another app".', 'Questo PDF non si può mostrare qui (forse è protetto). Prova "Apri con un\'altra app".')); }
  })();
  return () => { seen?.disconnect(); task?.destroy(); };
}
async function text(stage, it, alive, cannot) { try { const r = await call('text', it.id); if (!alive()) return; stage.replaceChildren(h('pre.plain-text', { tabIndex: 0 }, r.text.replace(/^\ufeff/, ''), r.cut && h('em', L('\n\nThe file is longer: only the first 4 MB are shown.', '\n\nIl file continua: sono mostrati solo i primi 4 MB.')))); } catch { cannot(); } }

// ------------------------------------------------------------------ notes
export async function openNote(it) {
  let body = ''; if (it) try { const r = await call('text', it.id); if (r.cut) { openViewer(it, [it]); return; } body = r.text; } catch (e) { oops(e); return; }
  let title = it?.name || ''; let saved = [title, body]; let timer = 0; let work = Promise.resolve(); let failed = false;
  const head = h('input.note-title', { type: 'text', placeholder: L('Title', 'Titolo'), value: title, maxLength: 180, spellcheck: false, 'aria-label': L('Title', 'Titolo') }); const area = h('textarea.note-text', { placeholder: L('Write here', 'Scrivi qui'), value: body, spellcheck: false, 'aria-label': L('Note', 'Nota') }); const info = h('small.muted'); const say = () => { info.textContent = it ? `${L('Edited ', 'Modificata ')}${date(it.modified)}` : L('New note, encrypted as you write', 'Nuova nota, cifrata mentre scrivi'); };
  const save = () => { clearTimeout(timer); work = work.then(async () => { const now = [head.value, area.value]; if ((now[0] === saved[0] && now[1] === saved[1]) || (!it && !now[0].trim() && !now[1].trim())) return; try { const r = await call('saveNote', it?.id || null, ...now); if (!it) items.list.push(r); it = r; saved = now; failed = false; changed(r); say(); } catch (e) { if (!failed) oops(e); failed = true; } }); return work; };
  const write = () => { clearTimeout(timer); timer = setTimeout(save, 900); }; head.addEventListener('input', write); area.addEventListener('input', write); window.__flush = save;
  const close = async () => { await save(); if (failed) return; end(); showHome(); }; const end = () => { window.__flush = null; removeEventListener('keydown', key, true); el.remove(); }; const key = (e) => { if (document.querySelector('.layer, .menu')) return; if (e.key === 'Escape') { e.stopPropagation(); close(); } if (e.key.toLowerCase() === 's' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); save(); } e.stopPropagation(); };
  const have = async () => { await save(); if (!it) toast(L('Write something first.', 'Prima scrivi qualcosa.'), 'bad'); return it; };
  const el = h('div.viewer.note-page', { role: 'dialog', 'aria-modal': 'true' }, h('div.view-bar', iconBtn('back', L('Back', 'Indietro'), close), h('div.view-name', info), h('div.tools', iconBtn('share', L('Export', 'Esporta'), async () => (await have()) && exportMenu(it)), iconBtn('delete', L('Delete', 'Elimina'), async () => { await save(); if (!it) { end(); return; } if (await remove([it.id])) end(); }))), h('div.note-body', head, area)); say(); document.body.append(el); addEventListener('keydown', key, true); (it ? area : head).focus(); area.setSelectionRange(0, 0);
}
