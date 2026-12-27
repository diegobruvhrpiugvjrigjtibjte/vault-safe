// The content of the safe: categories, grid, selection, adding, exporting.
import { app, L, call, h, icon, btn, iconBtn, toast, sheet, heading, confirm, options, menu, menuUnder, passwordField, textField, meter, segments, bytes, date, clock, plural, oops, explain } from './kit.js';
import { screen, setPref, restoreBackup } from './app.js';
import { openViewer, openNote } from './viewer.js';
import { showSettings } from './settings.js';
import { queueThumbs, stopThumbs } from './thumbs.js';

export const items = { list: [] };
let filter = 'all'; let query = ''; let selected = new Set(); let anchor = null; let grid = null; let shown = []; let cards = new Map(); let bodyEl = null; let topEl = null;
const KINDS = () => [['all', 'grid', L('All', 'Tutti')], ['photo', 'photo', L('Photos', 'Foto')], ['video', 'video', L('Videos', 'Video')], ['audio', 'audio', L('Audio', 'Audio')], ['doc', 'doc', L('Documents', 'Documenti')], ['note', 'note', L('Notes', 'Note')], ['other', 'file', L('Other', 'Altro')], ['fav', 'star', L('Favorites', 'Preferiti')]];
const matches = (i) => (filter === 'all' || (filter === 'fav' ? i.fav : i.kind === filter)) && (!query || i.name.toLowerCase().includes(query.toLowerCase()));
const SORT = { new: (a, b) => b.added - a.added, old: (a, b) => a.added - b.added, name: (a, b) => a.name.localeCompare(b.name, undefined, { numeric: true, sensitivity: 'base' }), size: (a, b) => b.size - a.size };
export const visible = () => shown;
export const ext = (name) => (/\.([a-z0-9]{1,5})$/i.exec(name)?.[1] || L('FILE', 'FILE')).toUpperCase();

export async function showHome() {
  items.list = await call('items'); selected.clear(); draw(); queueThumbs(items.list, changed);
}
/** The page around the grid; pages like the settings use the same frame. */
export function frame(active, header, body) {
  const count = (k) => items.list.filter((i) => (k === 'all' ? true : k === 'fav' ? i.fav : i.kind === k)).length;
  const link = (id, ico, name, n, action) => h('button', { type: 'button', class: active === id ? 'here' : '', 'aria-current': active === id ? 'page' : null, title: name, onclick: action }, icon(ico, 20), h('span', name), n !== undefined && h('em', String(n)));
  const side = h('nav.side', { 'aria-label': 'Vault Safe' },
    btn(L('Add', 'Aggiungi'), (e) => addMenu(e.currentTarget), 'main', 'add'),
    h('div.group', KINDS().map(([id, ico, name]) => { const n = count(id); return (n || id === 'all' || id === active) && link(id, ico, name, n, () => { filter = id; query = ''; selected.clear(); draw(); }); })),
    h('div.group.bottom', link('backup', 'backup', L('Backup', 'Backup'), undefined, () => backupMenu()), link('settings', 'settings', L('Settings', 'Impostazioni'), undefined, () => showSettings()), link('lock', 'lock', L('Lock', 'Blocca'), undefined, () => call('lock'))));
  return h('div.frame', side, h('main.page', header, body));
}
function draw() {
  const search = h('input', { type: 'search', placeholder: L('Search by name', 'Cerca per nome'), value: query, spellcheck: false, 'aria-label': L('Search by name', 'Cerca per nome'), oninput: () => { query = search.value; fill(); } });
  topEl = h('header.top'); bodyEl = h('div.scroll'); drawTop(search);
  screen('home', frame(filter, topEl, bodyEl), keys); document.querySelector('.frame').addEventListener('dragenter', dragStart); bodyEl.addEventListener('pointerdown', (e) => { if ((e.target === bodyEl || e.target === grid) && !e.button && selected.size) { selected.clear(); marks(); } }); fill();
}
function drawTop(search) {
  const title = KINDS().find((k) => k[0] === filter)[2]; const n = items.list.filter(matches); const size = n.reduce((s, i) => s + i.size, 0);
  topEl.replaceChildren(h('div.titles', h('h1', filter === 'all' ? L('Safe', 'Cassaforte') : title), h('p.muted.sum', `${plural(n.length, 'item', 'items', 'elemento', 'elementi')} · ${bytes(size)} · AES-256-GCM`)), h('label.search', icon('search', 19), search || topEl.querySelector('input')),
    iconBtn('sort', L('Sort', 'Ordina'), (e) => menuUnder(e.currentTarget, [['new', L('Newest first', 'Più recenti')], ['old', L('Oldest first', 'Meno recenti')], ['name', L('Name', 'Nome')], ['size', L('Size', 'Dimensione')]].map(([v, name]) => [app.state.settings.sort === v ? 'check' : 'sort', name, async () => { await setPref({ sort: v }); fill(); }]))));
}
function fill() {
  shown = items.list.filter(matches).sort(SORT[app.state.settings.sort] || SORT.new); cards = new Map();
  if (!items.list.length) { bodyEl.replaceChildren(empty()); return; }
  if (!shown.length) { bodyEl.replaceChildren(h('div.empty', icon('search', 44), h('h2', L('Nothing found', 'Nessun risultato')))); sum(); return; }
  grid = h('div.grid', { role: 'listbox', 'aria-multiselectable': 'true', 'aria-label': L('Items', 'Elementi') }, shown.map(card)); bodyEl.replaceChildren(grid); marks(); sum();
}
function sum() { const e = topEl.querySelector('.sum'); if (e) e.textContent = `${plural(shown.length, 'item', 'items', 'elemento', 'elementi')} · ${bytes(shown.reduce((s, i) => s + i.size, 0))} · AES-256-GCM`; }
const empty = () => h('div.empty', h('span.round', icon('lock', 40)), h('h2', L('Your safe is empty', 'La cassaforte è vuota')), h('p.muted', L('Drop photos, videos, documents or folders here, or use Add. They are encrypted before they are saved.', 'Trascina qui foto, video, documenti o cartelle, oppure usa Aggiungi. Vengono cifrati prima di essere salvati.')), btn(L('Add', 'Aggiungi'), (e) => addMenu(e.currentTarget), 'main', 'add'), h('small.muted', L('Encrypted on this computer with AES-256-GCM', 'Cifrata su questo computer con AES-256-GCM')));

const noteText = new Map(); let noteQueue = Promise.resolve();
function card(it) {
  const pic = ['photo', 'video'].includes(it.kind) && it.thumb; let face;
  if (pic) face = h('img', { src: `vsafe://app/t/${it.id}`, alt: '', loading: 'lazy', decoding: 'async', draggable: false, onerror: (e) => { e.target.replaceWith(icon(it.kind, 34)); } });
  else if (it.kind === 'note') { const p = h('p', noteText.get(`${it.id}${it.modified}`) || ''); face = h('div.note-face', h('b', it.name), p); if (!p.textContent) noteQueue = noteQueue.then(async () => { if (!p.isConnected) return; try { const { text } = await call('text', it.id, 600); noteText.set(`${it.id}${it.modified}`, text.slice(0, 300)); p.textContent = text.slice(0, 300); } catch { /* locked meanwhile */ } }); }
  else face = h('div.file-face', icon(it.kind === 'other' ? 'file' : it.kind, 38), h('small', ext(it.name)), h('span', it.name));
  const e = h('div.card', { class: `k-${it.kind}${pic ? ' pic' : ''}`, role: 'option', tabIndex: 0, title: it.name, 'aria-label': it.name, 'data-id': it.id,
    onclick: (ev) => { if (ev.shiftKey && anchor) range(it.id); else if (ev.ctrlKey || ev.metaKey || selected.size) pick(it.id); else openItem(it.id); },
    oncontextmenu: (ev) => { ev.preventDefault(); if (!selected.has(it.id)) { selected.clear(); marks(); } itemMenu(ev.clientX, ev.clientY, selected.size ? [...selected] : [it.id]); },
    onkeydown: (ev) => { if (ev.target !== e) return; if (ev.key === 'Enter') { ev.preventDefault(); openItem(it.id); } else if (ev.key === ' ') { ev.preventDefault(); pick(it.id); } },
  }, face, it.kind === 'video' && h('span.play', icon('play', 26)), it.dur && h('span.time', clock(it.dur)), it.fav && h('span.fav', icon('star', 17)), h('button.tick', { type: 'button', tabIndex: -1, 'aria-label': L('Select', 'Seleziona'), onclick: (ev) => { ev.stopPropagation(); pick(it.id); } }, icon('check', 15)));
  cards.set(it.id, e); return e;
}
/** An item changed (thumbnail ready, renamed...): only its card is drawn again. */
export function changed(it) { const i = items.list.findIndex((x) => x.id === it.id); if (i < 0) return; items.list[i] = it; const s = shown.findIndex((x) => x.id === it.id); if (s >= 0) shown[s] = it; const old = cards.get(it.id); if (old?.isConnected) { old.replaceWith(card(it)); marks(); } }
export function refresh() { if (document.body.dataset.screen === 'home') draw(); }
addEventListener('added', (e) => { if (!items.list.some((i) => i.id === e.detail.id)) items.list.push(e.detail); });
export function openItem(id) { const it = items.list.find((i) => i.id === id); if (!it) return; if (it.kind === 'note') openNote(it); else openViewer(it, shown); }

// ------------------------------------------------------------------ selection
function pick(id) { if (selected.has(id)) selected.delete(id); else selected.add(id); anchor = id; marks(); }
function range(id) { const a = shown.findIndex((i) => i.id === anchor); const b = shown.findIndex((i) => i.id === id); for (let i = Math.min(a, b); i <= Math.max(a, b); i += 1) if (shown[i]) selected.add(shown[i].id); marks(); }
function marks() {
  for (const [id, e] of cards) { const on = selected.has(id); e.classList.toggle('on', on); e.setAttribute('aria-selected', String(on)); } bodyEl.classList.toggle('selecting', selected.size > 0); document.querySelector('.selection')?.remove(); if (!selected.size) return; const ids = [...selected]; const fav = ids.every((id) => items.list.find((i) => i.id === id)?.fav);
  document.querySelector('.page').append(h('div.selection', iconBtn('close', L('Cancel', 'Annulla'), () => { selected.clear(); marks(); }), h('b.grow', L(`${ids.length} selected`, `${ids.length} ${ids.length === 1 ? 'selezionato' : 'selezionati'}`)), iconBtn(fav ? 'star' : 'star_border', fav ? L('Remove from favorites', 'Togli dai preferiti') : L('Add to favorites', 'Aggiungi ai preferiti'), () => favorite(ids, !fav)), iconBtn('export', L('Save a copy outside', 'Salva una copia fuori'), () => saveCopies(ids)), iconBtn('delete', L('Delete', 'Elimina'), () => remove(ids), 'danger')));
}
function keys(e) {
  if (document.querySelector('.viewer')) return; const typing = /INPUT|TEXTAREA/.test(e.target.tagName); const mod = e.ctrlKey || e.metaKey;
  if (mod && e.key.toLowerCase() === 'f') { e.preventDefault(); topEl.querySelector('input').select(); topEl.querySelector('input').focus(); } else if (mod && e.key.toLowerCase() === 'l' && app.state.platform !== 'darwin') { e.preventDefault(); call('lock'); } else if (typing) { if (e.key === 'Escape') { query = ''; e.target.value = ''; e.target.blur(); fill(); } } else if (mod && e.key.toLowerCase() === 'a') { e.preventDefault(); for (const i of shown) selected.add(i.id); marks(); } else if (mod && e.key.toLowerCase() === 'n') { e.preventDefault(); openNote(null); } else if (e.key === 'Escape') { selected.clear(); marks(); } else if ((e.key === 'Delete' || (e.key === 'Backspace' && e.metaKey)) && selected.size) remove([...selected]);
  else if (/^Arrow/.test(e.key) && cards.size) { e.preventDefault(); const list = shown.map((i) => i.id); const at = list.indexOf(document.activeElement?.dataset?.id); const cols = getComputedStyle(grid).gridTemplateColumns.split(' ').length; const next = at < 0 ? 0 : at + { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -cols, ArrowDown: cols }[e.key]; cards.get(list[Math.max(0, Math.min(list.length - 1, next))])?.focus(); }
}

// ------------------------------------------------------------------ actions
export async function favorite(ids, on) { try { await call('favorite', ids, on); for (const i of items.list) if (ids.includes(i.id)) i.fav = on || undefined; selected.clear(); refresh(); } catch (e) { oops(e); } }
export async function remove(ids) {
  const ok = await confirm({ title: ids.length === 1 ? L('Delete this item?', 'Eliminare questo elemento?') : `${L('Delete ', 'Eliminare ')}${ids.length}${L(' items?', ' elementi?')}`, text: L('It is removed from the safe for good. Backups made before still contain it.', 'Viene tolto dalla cassaforte per sempre. I backup fatti prima lo contengono ancora.'), yes: L('Delete', 'Elimina'), danger: true }); if (!ok) return false;
  try { await call('remove', ids); items.list = items.list.filter((i) => !ids.includes(i.id)); selected.clear(); refresh(); toast(L('Deleted.', 'Eliminato.')); return true; } catch (e) { oops(e); return false; }
}
export async function saveCopies(ids) { try { const r = await call('saveCopies', ids); if (r) { selected.clear(); if (document.body.dataset.screen === 'home' && bodyEl) marks(); toast(`${r.count}${r.count === 1 ? L(' saved outside the safe.', ' salvato fuori dalla cassaforte.') : L(' saved outside the safe.', ' salvati fuori dalla cassaforte.')}`); } } catch (e) { oops(e); } }
export async function rename(it) {
  let name = null; await sheet((close) => { const f = textField(L('Name', 'Nome'), it.name); setTimeout(() => { const dot = it.name.lastIndexOf('.'); f.input.setSelectionRange(0, dot > 0 ? dot : it.name.length); }, 0); return h('form', { onsubmit: (e) => { e.preventDefault(); if (f.input.value.trim()) { name = f.input.value; close(); } } }, h('h2', L('Rename', 'Rinomina')), f, h('div.actions', btn(L('Cancel', 'Annulla'), () => close()), submit(L('Save', 'Salva')))); });
  if (!name) return it; try { const r = await call('rename', it.id, name); changed(r); return r; } catch (e) { oops(e); return it; }
}
const submit = (text) => { const b = btn(text, null, 'main'); b.type = 'submit'; return b; };
export function details(it) {
  const type = { photo: L('Photo', 'Foto'), video: 'Video', audio: 'Audio', doc: L('Document', 'Documento'), note: L('Note', 'Nota'), other: 'File' }[it.kind]; const rows = [[L('Type', 'Tipo'), `${type}${it.kind === 'note' ? '' : ` · ${ext(it.name)}`}`], [L('Size', 'Dimensione'), bytes(it.size)], it.w && it.h && [L('Resolution', 'Risoluzione'), `${it.w} × ${it.h}`], it.dur && [L('Length', 'Durata'), clock(it.dur)], [L('Added', 'Aggiunto'), date(it.added)], [L('Edited', 'Modificato'), date(it.modified)], [L('Encryption', 'Cifratura'), L('AES-256-GCM, own key, 256 KB blocks', 'AES-256-GCM, chiave propria, blocchi da 256 KB')]];
  return sheet((close) => [h('h2.break', it.name), h('dl', rows.filter(Boolean).map(([k, v]) => [h('dt', k), h('dd', v)])), h('div.actions', btn('OK', () => close(), 'main'))]);
}
export function exportMenu(it) {
  return options(it.name, null, [['shield', L('Export as .vault', 'Esporta come .vault'), L('With a password, opens in every Vault Semplice app', 'Con una password, si apre in tutte le app Vault Semplice'), () => exportVault(it)], ['key', L('Encrypt for a public key', 'Cifra per una chiave pubblica'), L('Post-quantum, for a .vspub of a contact', 'Post-quantum, per la .vspub di un contatto'), async () => { try { if (await call('exportForKey', it.id)) toast(L('.vault file saved.', 'File .vault salvato.')); } catch (e) { oops(e); } }], ['open', L('Open with another app', 'Apri con un\'altra app'), L('A temporary copy, deleted when the safe locks', 'Una copia temporanea, cancellata quando la cassaforte si blocca'), () => call('openWith', it.id).catch(oops)], ['export', L('Save a copy outside', 'Salva una copia fuori'), L('Not encrypted: readable by anyone', 'Non cifrata: leggibile da chiunque'), () => saveCopies([it.id])]]);
}
async function exportVault(it) {
  let level = 'standard'; let password = null; await sheet((close) => {
    const p = passwordField(L('Password for this file (at least 10 characters)', 'Password per questo file (almeno 10 caratteri)')); const q = passwordField(L('Repeat the password', 'Ripeti la password')); const error = h('p.error', { role: 'alert' });
    return h('form', { onsubmit: (e) => { e.preventDefault(); if ([...p.input.value].length < 10) { error.textContent = L('The password needs at least 10 characters.', 'La password deve avere almeno 10 caratteri.'); return; } if (p.input.value !== q.input.value) { error.textContent = L('The two passwords are different.', 'Le due password non coincidono.'); return; } password = p.input.value; close(); } }, ...heading(L('Export as .vault', 'Esporta come .vault'), L('Format 4 with Argon2id: it opens on vaultsemplice.com, in the CLI and in the Windows, macOS, Linux and Android apps.', 'Formato 4 con Argon2id: si apre su vaultsemplice.com, nella CLI e nelle app Windows, macOS, Linux e Android.')), p, meter(p.input), q, h('p.label', L('Protection level', 'Livello di protezione')), segments([['standard', 'Standard'], ['alta', L('High', 'Alta')], ['massima', L('Maximum', 'Massima')]], level, (v) => { level = v; }), error, h('div.actions', btn(L('Cancel', 'Annulla'), () => close()), submit(L('Create the .vault file', 'Crea il file .vault'))));
  }); if (!password) return; try { if (await call('exportVault', it.id, password, level)) toast(L('.vault file saved.', 'File .vault salvato.')); } catch (e) { oops(e); }
}
function itemMenu(x, y, ids) {
  const it = ids.length === 1 && items.list.find((i) => i.id === ids[0]); const fav = ids.every((id) => items.list.find((i) => i.id === id)?.fav);
  menu(x, y, [it && ['open', L('Open', 'Apri'), () => openItem(it.id)], it && ['edit', L('Rename', 'Rinomina'), () => rename(it)], [fav ? 'star' : 'star_border', fav ? L('Remove from favorites', 'Togli dai preferiti') : L('Add to favorites', 'Aggiungi ai preferiti'), () => favorite(ids, !fav)], it && ['share', L('Export…', 'Esporta…'), () => exportMenu(it)], ['export', L('Save a copy outside', 'Salva una copia fuori'), () => saveCopies(ids)], it && ['info', L('Details', 'Dettagli'), () => details(it)], '-', ['delete', L('Delete', 'Elimina'), () => remove(ids), 'danger']]);
}

// ------------------------------------------------------------------ adding
function addMenu() {
  options(L('Add to the safe', 'Aggiungi alla cassaforte'), L('Everything is encrypted on the computer before it is saved.', 'Tutto viene cifrato sul computer prima di essere salvato.'), [
    ['photo', L('Photos and videos', 'Foto e video'), L('One or many', 'Una o tante'), () => add(() => call('pickImport', 'media'))], ['file', L('Files and documents', 'File e documenti'), L('PDF, Office, audio, anything', 'PDF, Office, audio, qualsiasi file'), () => add(() => call('pickImport', 'files'))], ['folder', L('A whole folder', 'Una cartella intera'), L('With everything inside it', 'Con tutto quello che contiene'), () => add(() => call('pickImport', 'folder'))],
    ['camera', L('Take a photo or a video', 'Scatta una foto o un video'), L('With the webcam, straight into the safe', 'Con la webcam, direttamente nella cassaforte'), camera], ['note', L('New note', 'Nuova nota'), L('Codes, accounts, anything to keep private', 'Codici, conti, tutto ciò che vuoi tenere privato'), () => openNote(null)], ['lock', L('Open a .vault file', 'Apri un file .vault'), L('Made with any Vault Semplice app', 'Creato con qualsiasi app Vault Semplice'), addVault]]);
}
export async function add(work) {
  let r; try { r = await work(); } catch (e) { oops(e); refresh(); return; } if (!app.state.open) return; items.list = await call('items').catch(() => items.list); refresh(); queueThumbs(items.list, changed); if (!r) return;
  if (r.failed.length) toast(`${plural(r.failed.length, 'file was not added', 'files were not added', 'file non aggiunto', 'file non aggiunti')}: ${r.failed[0].name}. ${explain(r.failed[0])}`, 'bad'); if (!r.count) return;
  const yes = await confirm({ title: r.count === 1 ? L('Delete the original?', 'Eliminare l\'originale?') : L('Delete the originals?', 'Eliminare gli originali?'), text: L(`${r.count === 1 ? 'The file is' : `${r.count} files are`} now encrypted in the safe. The copies outside can still be read by anyone who uses this computer. They are deleted for good, not moved to the bin, and only after checking that the encrypted copy is identical.`, `${r.count === 1 ? 'Il file ora è cifrato' : `${r.count} file ora sono cifrati`} nella cassaforte. Le copie fuori restano leggibili da chi usa questo computer. Vengono eliminate per sempre, senza passare dal cestino, e solo dopo aver controllato che la copia cifrata sia identica.`), yes: r.count === 1 ? L('Delete the original', 'Elimina l\'originale') : `${L('Delete the ', 'Elimina i ')}${r.count}${L(' originals', ' originali')}`, no: L('Keep them', 'Tienili'), danger: true });
  if (!yes) return; try { const d = await call('deleteOriginals', r.token); toast(d.deleted === d.total ? L('Originals deleted.', 'Originali eliminati.') : `${d.deleted}${L(' of ', ' su ')}${d.total}${L(' deleted. The others are in use, protected or changed since.', ' eliminati. Gli altri sono in uso, protetti o cambiati nel frattempo.')}`, d.deleted === d.total ? '' : 'bad'); } catch (e) { oops(e); }
}
async function addVault() {
  let v; try { v = await call('pickVault'); } catch (e) { oops(e); return; } if (!v) return; let added = null; let key = null; const pq = v.kind === 'post-quantum';
  await sheet((close) => {
    const p = passwordField(pq ? L('Private key password', 'Password della chiave privata') : L('Vault password', 'Password del vault')); const error = h('p.error', { role: 'alert' }); const go = submit(L('Open and keep in the safe', 'Apri e tieni nella cassaforte'));
    const pickKey = pq && btn(L('Choose the private key', 'Scegli la chiave privata'), async () => { try { const k = await call('pickKey'); if (k) { key = k; pickKey.lastChild.textContent = k.name; } } catch (e) { oops(e); } }, '', 'key');
    return h('form', { onsubmit: async (e) => { e.preventDefault(); if (pq && !key) { error.textContent = L('Choose the private key first.', 'Prima scegli la chiave privata.'); return; } if (!p.input.value) return; go.disabled = true; p.input.disabled = true; error.textContent = ''; try { added = await call('openVault', v.token, p.input.value, key?.token); close(); } catch (x) { go.disabled = false; p.input.disabled = false; error.textContent = explain(x); p.input.select(); } } }, ...heading(v.name, pq ? L('Encrypted for a public key (post-quantum). Choose your private key (.vspriv) and type its password.', 'Cifrato per una chiave pubblica (post-quantum). Scegli la tua chiave privata (.vspriv) e scrivi la sua password.') : L('Type the password of this vault. Its content is then encrypted again inside the safe.', 'Scrivi la password di questo vault. Il contenuto viene poi cifrato di nuovo dentro la cassaforte.')), pickKey, p, error, h('div.actions', btn(L('Cancel', 'Annulla'), () => close()), go));
  }, { dismiss: false }); if (added) { toast(L('Added: ', 'Aggiunto: ') + added.name); await showHome(); }
}
async function camera() {
  let stream = null; let rec = null; let id = null; let chain = Promise.resolve(); let start = 0; let timer = 0; const stamp = () => { const d = new Date(); const p = (n) => String(n).padStart(2, '0'); return `${d.getFullYear()}${p(d.getMonth() + 1)}${p(d.getDate())}_${p(d.getHours())}${p(d.getMinutes())}${p(d.getSeconds())}`; };
  try { stream = await navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 1920 }, height: { ideal: 1080 } } }); } catch (e) { toast(e.name === 'NotFoundError' ? L('No webcam was found.', 'Nessuna webcam trovata.') : L('The webcam cannot be used. Check that it is free and allowed in the privacy settings of the system.', 'La webcam non si può usare. Controlla che sia libera e consentita nelle impostazioni di privacy del sistema.'), 'bad'); return; }
  const done = []; const video = h('video.cam', { autoplay: true, muted: true, playsInline: true }); video.srcObject = stream; const time = h('span.rec');
  await sheet((close) => {
    const shoot = btn(L('Take a photo', 'Scatta una foto'), async () => { const c = document.createElement('canvas'); c.width = video.videoWidth; c.height = video.videoHeight; c.getContext('2d').drawImage(video, 0, 0); const b = await new Promise((r) => { c.toBlob(r, 'image/jpeg', 0.94); }); video.classList.add('flash'); setTimeout(() => video.classList.remove('flash'), 200); try { done.push(await call('addBytes', `IMG_${stamp()}.jpg`, 'image/jpeg', await b.arrayBuffer())); toast(L('Photo saved in the safe.', 'Foto salvata nella cassaforte.')); } catch (e) { oops(e); } }, 'main', 'camera');
    const record = btn(L('Record a video', 'Registra un video'), async () => {
      if (rec) { rec.stop(); return; } try { const a = await navigator.mediaDevices.getUserMedia({ audio: true }); for (const t of a.getTracks()) stream.addTrack(t); } catch { /* video without sound */ }
      const type = ['video/mp4;codecs=avc1.640028,mp4a.40.2', 'video/webm;codecs=vp9,opus', 'video/webm'].find((t) => MediaRecorder.isTypeSupported(t)); id = await call('recordStart', `VID_${stamp()}.${type.startsWith('video/mp4') ? 'mp4' : 'webm'}`, type.split(';')[0]); rec = new MediaRecorder(stream, { mimeType: type, videoBitsPerSecond: 8e6 });
      rec.ondataavailable = (e) => { chain = chain.then(async () => call('recordChunk', id, await e.data.arrayBuffer())); }; rec.onstop = async () => { clearInterval(timer); time.textContent = ''; try { await chain; done.push(await call('recordEnd', id, true)); toast(L('Video saved in the safe.', 'Video salvato nella cassaforte.')); } catch (e) { call('recordEnd', id, false).catch(() => {}); oops(e); } rec = null; for (const t of stream.getAudioTracks()) { t.stop(); stream.removeTrack(t); } record.lastChild.textContent = L('Record a video', 'Registra un video'); shoot.disabled = false; end.disabled = false; };
      rec.start(1000); start = Date.now(); time.textContent = '0:00'; timer = setInterval(() => { time.textContent = clock(Date.now() - start); }, 500); record.lastChild.textContent = L('Stop', 'Ferma'); shoot.disabled = true; end.disabled = true;
    }, '', 'video'); const end = btn(L('Done', 'Fatto'), () => close()); return [h('div.cam-box', video, time), h('div.actions', end, record, shoot)];
  }, { wide: true, dismiss: false }); for (const t of stream.getTracks()) t.stop(); if (done.length) showHome();
}
function backupMenu() {
  options(L('Backup', 'Backup'), null, [['backup', L('Create a backup', 'Crea un backup'), L('One encrypted .vsafe file. It opens only with the master password, on any computer or phone.', 'Un file .vsafe cifrato. Si apre solo con la password principale, su qualsiasi computer o telefono.'), createBackup], ['import', L('Restore a backup', 'Ripristina un backup'), L('Adds the items of a .vsafe file to this safe.', 'Aggiunge a questa cassaforte gli elementi di un file .vsafe.'), restoreBackup]]);
}
export async function createBackup() { try { if (await call('backup')) toast(L('Backup saved. Keep it somewhere else too (USB stick, another disk).', 'Backup salvato. Tienine una copia anche altrove (chiavetta, altro disco).')); } catch (e) { oops(e); } }

let dropping = null;
function dragStart(e) {
  if (dropping || document.querySelector('.layer, .viewer') || ![...e.dataTransfer.types].includes('Files')) return; const end = () => { dropping?.remove(); dropping = null; };
  dropping = h('div.drop', { ondragleave: end, ondrop: (x) => { x.preventDefault(); const paths = window.safe.paths(x.dataTransfer.files); end(); if (paths.length) add(() => call('importPaths', paths)); } }, h('div', icon('lock', 46), h('b', L('Drop to encrypt', 'Rilascia per cifrare')))); document.body.append(dropping);
}
addEventListener('pagehide', stopThumbs);
