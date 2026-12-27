// Start, first steps, unlocking. The rest: home.js, viewer.js, settings.js.
import { app, L, call, h, icon, btn, iconBtn, toast, sheet, heading, confirm, passwordField, meter, segments, wait, oops, explain, bioText, clock } from './kit.js';
import { createDial } from './dial.js';
import { createPattern } from './pattern.js';
import { showHome } from './home.js';

const root = document.getElementById('app'); const bar = document.getElementById('bar');
let snow = null; let screenKeys = null; let tryBioOnce = true;
addEventListener('keydown', (e) => { if (!document.querySelector('#layers .layer, .menu')) screenKeys?.(e); });
/** Shows a screen. keys: keyboard handler that lives as long as the screen. */
export function screen(name, content, keys = null) { screenKeys = keys; document.body.dataset.screen = name; root.replaceChildren(...[content].flat()); }
export async function setPref(changes) { app.state.settings = await call('set', changes); look(); }
export function look() {
  const s = app.state.settings; const dark = s.theme === 'dark' || (s.theme === 'system' && matchMedia('(prefers-color-scheme: dark)').matches);
  document.documentElement.dataset.theme = dark ? 'dark' : 'light'; document.documentElement.lang = s.lang; document.body.dataset.platform = app.state.platform; snow?.set(s.snow, s.snowSeason);
  requestAnimationFrame(() => dispatchEvent(new Event('look')));
}
matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => app.state && look());

function topBar(redraw) {
  bar.replaceChildren(h('img', { src: '/logo.svg', width: 20, height: 20, alt: '' }), h('span', 'Vault Safe'), redraw ? h('div.lang', segments([['en', 'EN'], ['it', 'IT']], app.state.settings.lang, async (v) => { await setPref({ lang: v }); redraw(); })) : '');
}
export async function enter(state) {
  if (state) app.state = state; look(); topBar(); snowReady();
  if (app.state.exists && app.state.open) showHome(); else if (app.state.damaged) damaged(); else if (app.state.exists) lockScreen(); else welcome();
}
function snowReady() {
  if (snow || !window.VaultSnow) return;
  // never over photos and videos, never on the keys of the PIN: the clean ones would give the code away
  snow = window.VaultSnow.create({ root: () => document.body, selector: '.btn:not(.key), .side button, .chip, .card', active: () => !document.querySelector('.viewer') && !document.querySelector('.pin') });
  snow.set(app.state.settings.snow, app.state.settings.snowSeason);
}

// ------------------------------------------------------------------ first steps
function welcome() {
  topBar(welcome); const dial = createDial(250);
  const point = (ico, title, text) => h('li', h('span.badge', icon(ico)), h('div', h('b', title), h('p', text)));
  screen('welcome', h('main.intro', h('div.hero', dial.el), h('div.panel',
    h('h1', 'Vault Safe'), h('p.lead', L('A safe for your files, on this computer only.', 'Una cassaforte per i tuoi file, solo su questo computer.')),
    h('ul.points',
      point('lock', L('Encrypted before it is saved', 'Cifrato prima di essere salvato'), L('Photos, videos, documents and notes, with AES-256-GCM and Argon2id: the same engine as every Vault Semplice app.', 'Foto, video, documenti e note, con AES-256-GCM e Argon2id: lo stesso motore di tutte le app Vault Semplice.')),
      point('fingerprint', L('Open it your way', 'Aprila come preferisci'), { hello: L('Windows Hello with face or fingerprint, PIN, pattern or password.', 'Windows Hello con volto o impronta, PIN, sequenza o password.'), touchid: L('Touch ID, PIN, pattern or password.', 'Touch ID, PIN, sequenza o password.') }[app.state.bioKind] || L('PIN, pattern or password.', 'PIN, sequenza o password.')),
      point('shield', L('Nothing leaves the computer', 'Niente esce dal computer'), L('No account and no connection to the internet. Backups are encrypted files, and move between phone and computer.', 'Nessun account e nessun collegamento a internet. I backup sono file cifrati, e passano dal telefono al computer.'))),
    h('div.stack', btn(L('Create my safe', 'Crea la mia cassaforte'), choosePassword, 'main'), btn(L('Restore a backup', 'Ripristina un backup'), () => restoreBackup(), '', 'import')))));
  dial.intro(); if (app.state.pendingBackup) { app.state.pendingBackup = false; restoreBackup(); }
}
function choosePassword() {
  topBar(choosePassword); const a = passwordField(L('Password (at least 10 characters)', 'Password (almeno 10 caratteri)'), { autofocus: true }); const b = passwordField(L('Repeat the password', 'Ripeti la password')); const error = h('p.error', { role: 'alert' }); const dial = createDial(190); for (const x of [a, b]) x.input.addEventListener('input', () => { error.textContent = ''; });
  const go = btn(L('Create the safe', 'Crea la cassaforte'), null, 'main'); go.type = 'submit';
  const form = h('form.panel', { onsubmit: async (e) => {
    e.preventDefault(); if ([...a.input.value.normalize('NFC')].length < 10) { error.textContent = L('The password needs at least 10 characters.', 'La password deve avere almeno 10 caratteri.'); a.input.focus(); return; }
    if (a.input.value !== b.input.value) { error.textContent = L('The two passwords are different.', 'Le due password non coincidono.'); b.input.focus(); return; }
    error.textContent = ''; for (const x of form.elements) x.disabled = true; go.textContent = L('Creating the keys…', 'Creo le chiavi…'); dial.busy(true);
    try { app.state = await call('create', a.input.value); a.input.value = ''; b.input.value = ''; await dial.unlock(); quickUnlock(); } catch (x) { dial.busy(false); oops(x); choosePassword(); }
  } }, h('h1', L('Master password', 'Password principale')), h('p.lead', L('It opens the safe on any computer or phone and restores your backups. The faster ways in come next.', 'Apre la cassaforte su qualsiasi computer o telefono e ripristina i backup. Gli accessi rapidi arrivano dopo.')),
  a, meter(a.input), b, h('p.hint.warn', icon('warning'), h('span', L('Nobody can recover this password, not even Vault Semplice. Write it down somewhere safe.', 'Nessuno può recuperare questa password, nemmeno Vault Semplice. Scrivila in un posto sicuro.'))), error, h('div.stack', go, btn(L('Back', 'Indietro'), welcome)));
  screen('password', h('main.intro', h('div.hero', dial.el), form)); dial.draw(); a.input.focus();
}

/** The rows with the quick ways in, used by the first steps and by the settings. */
export async function quickRows(redraw) {
  const o = await call('quickOptions'); const m = app.state.methods; const rows = []; const B = bioText();
  const row = (ico, name, note, on, action, disabled) => h('button.row', { type: 'button', class: on ? 'on' : '', disabled, onclick: action }, h('span.badge', icon(ico)), h('span.grow', h('b', name), h('small', note)), on ? icon('check_circle', 22) : icon('chevron', 18));
  const manage = async (method, name, change) => { const r = await sheet((close) => [...heading(name, L('Active on this computer.', 'Attivo su questo computer.')), h('div.actions', btn(L('Turn off', 'Disattiva'), () => close('off'), 'danger'), change && btn(L('Change', 'Cambia'), () => close('change'), 'main'))]); if (r === 'off') { app.state = await call('removeMethod', method); redraw(); } else if (r === 'change') change(); };
  if (o.kind) rows.push(row('fingerprint', B.name, m.bio ? L('Active', 'Attivo') : o.bio ? B.note : B.off, m.bio, async (e) => {
    if (m.bio) { manage('bio', B.name); return; } e.currentTarget.disabled = true;
    try { app.state = await call('enableBio'); toast(L(`${B.name} is on.`, `${B.name} attivo.`)); } catch (x) { oops(x); } redraw();
  }, !m.bio && !o.bio));
  const noKey = L('This system has no protected keyring (GNOME Keyring or KWallet), so only the password can be used.', 'Questo sistema non ha un portachiavi protetto (GNOME Keyring o KWallet), quindi si può usare solo la password.');
  rows.push(row('dialpad', 'PIN', m.pin ? L('Active', 'Attivo') : o.device ? L('4 to 12 digits', 'Da 4 a 12 cifre') : noKey, m.pin, () => (m.pin ? manage('pin', 'PIN', () => choosePin(redraw)) : choosePin(redraw)), !o.device && !m.pin));
  rows.push(row('pattern', L('Pattern', 'Sequenza'), m.pat ? L('Active', 'Attivo') : o.device ? L('Join at least 4 dots', 'Unisci almeno 4 punti') : noKey, m.pat, () => (m.pat ? manage('pat', L('Pattern', 'Sequenza'), () => choosePattern(redraw)) : choosePattern(redraw)), !o.device && !m.pat));
  return rows;
}
async function quickUnlock() {
  topBar(quickUnlock); const rows = await quickRows(quickUnlock); const any = Object.keys(app.state.methods).length;
  screen('quick', h('main.intro.single', h('div.panel', h('h1', L('Quick unlock', 'Sblocco rapido')), h('p.lead', L('Choose how to open the safe every day. The master password always works too.', 'Scegli come aprire la cassaforte ogni giorno. La password principale funziona sempre.')), h('div.rows', rows),
    h('p.hint', icon('info'), h('span', L('These ways in work only on this computer. PIN and pattern stop after 5 wrong tries; then the password is needed.', 'Questi accessi funzionano solo su questo computer. PIN e sequenza si disattivano dopo 5 tentativi sbagliati; poi serve la password.'))), h('div.stack', btn(any ? L('Open my safe', 'Apri la mia cassaforte') : L('Password only, continue', 'Solo password, continua'), () => enter(), 'main')))));
}

// ------------------------------------------------------------------ PIN pad and pattern
function pinPad({ length, onDigit, onDone }) {
  let v = ''; let off = false; const dots = h('div.dots', { 'aria-hidden': 'true' }); const show = () => dots.replaceChildren(...Array.from({ length: Math.max(length || 0, v.length, length ? 0 : 4) }, (_, i) => h('i', { class: i < v.length ? 'on' : '' })));
  const type = (d) => { if (off || v.length >= 12) return; v += d; onDigit?.(Number(d)); show(); if (length && v.length === length) onDone(v); }; const back = () => { if (!off) { v = v.slice(0, -1); show(); } }; const enterKey = () => { if (!off && !length && v.length >= 4) onDone(v); };
  const key = (d) => h('button.btn.key', { type: 'button', tabIndex: -1, onclick: () => type(d) }, d);
  const el = h('div.pin', dots, h('div.keys', [...'123456789'].map(key), length ? h('span') : h('button.btn.key.small', { type: 'button', 'aria-label': L('Continue', 'Continua'), onclick: enterKey }, icon('check', 26)), key('0'), h('button.btn.key.small', { type: 'button', 'aria-label': L('Delete', 'Cancella'), onclick: back }, icon('backspace', 24))));
  show(); return { el, clear() { v = ''; show(); }, enable(on) { off = !on; el.classList.toggle('off', off); }, keys(e) { if (e.ctrlKey || e.metaKey || e.altKey) return; if (/^\d$/.test(e.key)) { e.preventDefault(); type(e.key); } else if (e.key === 'Backspace') back(); else if (e.key === 'Enter') { e.preventDefault(); enterKey(); } } };
}
function choosePin(done) { // twice, in a sheet over the page it was asked from
  let first = null; sheet((close) => {
    const title = h('h2'); const text = h('p.muted'); const say = () => { title.textContent = first ? L('Repeat the PIN', 'Ripeti il PIN') : L('Choose a PIN', 'Scegli un PIN'); text.textContent = first ? L('Type it once more to confirm.', 'Scrivilo ancora una volta per conferma.') : L('4 to 12 digits, then Enter. Avoid dates and 1234.', 'Da 4 a 12 cifre, poi Invio. Evita date e 1234.'); };
    const pad = pinPad({ onDone: async (v) => { if (!first) { first = v; pad.clear(); say(); return; } if (v !== first) { first = null; pad.clear(); say(); toast(L('The two PINs were different. Start again.', 'I due PIN erano diversi. Ricomincia.'), 'bad'); return; } pad.enable(false); text.textContent = L('Saving…', 'Salvataggio…'); try { app.state = await call('setSecret', 'pin', v); toast(L('PIN saved.', 'PIN salvato.')); } catch (e) { oops(e); } removeEventListener('keydown', pad.keys); close(true); } });
    addEventListener('keydown', pad.keys); say(); const box = [title, text, pad.el, h('div.actions', btn(L('Cancel', 'Annulla'), () => close()))]; box[0].pad = pad; choosePin.pad = pad; return box;
  }, { cls: 'center' }).then(() => { removeEventListener('keydown', choosePin.pad.keys); done(); });
}
function choosePattern(done) {
  let first = null; sheet((close) => {
    const title = h('h2'); const text = h('p.muted'); const say = (t) => { title.textContent = first ? L('Draw it again', 'Disegnala di nuovo') : L('Draw a pattern', 'Disegna una sequenza'); text.textContent = t || (first ? L('To confirm.', 'Per conferma.') : L('Join at least 4 dots.', 'Unisci almeno 4 punti.')); };
    const p = createPattern({ onDone: async (v) => {
      if (v.length < 4) { p.wrong(); return; } if (!first) { first = v; await wait(350); p.clear(); say(); return; }
      if (v !== first) { p.wrong(); first = null; say(L('The two patterns were different. Start again.', 'Le due sequenze erano diverse. Ricomincia.')); return; }
      p.enable(false); text.textContent = L('Saving…', 'Salvataggio…'); try { app.state = await call('setSecret', 'pat', v); toast(L('Pattern saved.', 'Sequenza salvata.')); } catch (e) { oops(e); } close(true);
    } }); say(); return [title, text, p.el, h('div.actions', btn(L('Cancel', 'Annulla'), () => close()))];
  }, { cls: 'center' }).then(done);
}

// ------------------------------------------------------------------ lock screen
function lockScreen(method) {
  topBar(() => lockScreen(method)); const m = app.state.methods; const B = bioText(); method ||= m.pin ? 'pin' : m.pat ? 'pat' : 'pw'; if (method !== 'pw' && !m[method]) method = 'pw';
  const dial = createDial(method === 'pw' ? 250 : 210); const prompt = h('p.prompt', { role: 'status' }); const input = h('div.entry'); let ctl = null; let timer = 0; let busy = false;
  const ask = { pin: L('Enter your PIN', 'Inserisci il PIN'), pat: L('Draw your pattern', 'Disegna la sequenza'), pw: L('Enter your master password', 'Inserisci la password principale') }[method];
  const say = (t, bad) => { prompt.textContent = t; prompt.classList.toggle('bad', Boolean(bad)); }; const enable = (on) => { ctl?.enable(on); for (const b of side.querySelectorAll('button')) b.disabled = !on && busy; };
  const pause = () => { const left = app.state.lockUntil - Date.now(); clearTimeout(timer); if (left <= 0) { app.state.lockUntil = 0; enable(true); say(L('You can try again.', 'Puoi riprovare.')); ctl?.focus?.(); return; } enable(false); say(L('Too many wrong attempts. Try again in ', 'Troppi tentativi sbagliati. Riprova tra ') + clock(left), true); timer = setTimeout(pause, 500); };
  const opened = async (state) => { app.state = state; await dial.unlock(); if (!state.open) return; enter(); report(); };
  const attempt = async (secret) => {
    if (busy) return; busy = true; enable(false); say(L('Opening…', 'Apertura…')); dial.busy(true);
    try { await opened(await call('unlock', method, secret)); } catch (e) {
      busy = false; if (e.code === 'erased') { app.state = await call('state'); toast(L('10 wrong passwords: the safe was erased, as set in the settings.', '10 password sbagliate: la cassaforte è stata cancellata, come previsto nelle impostazioni.'), 'bad'); enter(); return; }
      if (e.data?.wait) app.state.lockUntil = Date.now() + e.data.wait; ctl?.wrong?.(); ctl?.clear?.(); dial.shake();
      if (e.code === 'lockedOut' || e.code === 'noDevice') { app.state = await call('state'); toast(e.code === 'noDevice' ? explain(e) : L('5 wrong tries: this way in was turned off. Use the master password.', '5 tentativi sbagliati: questo accesso è stato disattivato. Usa la password principale.'), 'bad'); lockScreen('pw'); return; }
      if (app.state.lockUntil > Date.now()) { pause(); return; } enable(true); ctl?.focus?.();
      if (e.code !== 'auth') { say(explain(e), true); return; } const left = e.data.left;
      say(method === 'pw' ? L('Wrong password.', 'Password sbagliata.') : `${method === 'pin' ? L('Wrong PIN', 'PIN sbagliato') : L('Wrong pattern', 'Sequenza sbagliata')} · ${left === 1 ? L('1 try left', '1 tentativo rimasto') : `${left} ${L('tries left', 'tentativi rimasti')}`}`, true);
    }
  };
  const biometric = async () => {
    if (busy || app.state.lockUntil > Date.now()) return; busy = true; enable(false); say(L(`Waiting for ${B.name}…`, `In attesa di ${B.name}…`)); dial.busy(true);
    try { await opened(await call('unlockBio')); } catch (e) { busy = false; dial.busy(false); enable(true); say(ask); if (e.code === 'bioChanged') { app.state = await call('state'); toast(L(`${B.name} changed on this computer, so it was turned off here. Open with the password, then turn it on again in the settings.`, `${B.name} è cambiato su questo computer, quindi qui è stato disattivato. Apri con la password e riattivalo dalle impostazioni.`), 'bad'); lockScreen(); return; } if (e.code === 'wait') { app.state = await call('state'); pause(); return; } oops(e); ctl?.focus?.(); }
  };
  if (method === 'pin') { ctl = pinPad({ length: m.pin.length, onDigit: (d) => dial.digit(d), onDone: attempt }); input.append(ctl.el); }
  if (method === 'pat') { let way = 1; const p = createPattern({ onStart: () => say(ask), onDot: () => { way = -way; dial.nudge(36 * way); }, onDone: (v) => { if (v.length < 4) p.wrong(); else attempt(v); } }); ctl = { enable: p.enable, wrong: p.wrong }; input.append(p.el); }
  if (method === 'pw') {
    const f = passwordField(L('Master password', 'Password principale')); const go = btn(L('Open', 'Apri'), null, 'main'); go.type = 'submit'; f.input.addEventListener('input', () => dial.nudge(-14));
    input.append(h('form.open-form', { onsubmit: (e) => { e.preventDefault(); if (f.input.value) attempt(f.input.value); } }, f, go)); ctl = { enable(on) { f.input.disabled = !on; go.disabled = !on; }, clear() { f.input.value = ''; }, focus() { f.input.focus(); } };
  }
  const chip = (id, ico, name, action) => id !== method && h('button.chip', { type: 'button', onclick: action }, icon(ico, 18), name);
  const side = h('div.chips', m.bio && chip('bio', 'fingerprint', B.name, biometric), m.pin && chip('pin', 'dialpad', 'PIN', () => lockScreen('pin')), m.pat && chip('pat', 'pattern', L('Pattern', 'Sequenza'), () => lockScreen('pat')), chip('pw', 'key', L('Password', 'Password'), () => lockScreen('pw')));
  say(ask); screen('lock', h('main.lock', { class: `by-${method}` }, dial.el, prompt, input, side), method === 'pin' ? ctl.keys : null);
  dial.intro(); ctl?.focus?.(); if (app.state.lockUntil > Date.now()) pause(); else if (m.bio && tryBioOnce && document.hasFocus() && !app.state.test) { tryBioOnce = false; setTimeout(biometric, 700); }
}
async function report() {
  const news = app.state.news || []; if (!news.length) return; const names = { pw: L('password', 'password'), pin: 'PIN', pat: L('pattern', 'sequenza') };
  await sheet((close) => [...heading(news.length === 1 ? L('1 wrong attempt', '1 tentativo sbagliato') : `${news.length} ${L('wrong attempts', 'tentativi sbagliati')}`, L('Someone tried to open the safe since your last visit.', 'Qualcuno ha provato ad aprire la cassaforte dalla tua ultima visita.')), h('ul.log', news.slice(-8).reverse().map((x) => h('li', h('span', new Date(x.t).toLocaleString(L('en-GB', 'it-IT'))), h('b', names[x.m] || x.m)))), h('div.actions', btn(L('OK', 'Ho capito'), () => close(), 'main'))]); call('logSeen').catch(() => {});
}
function damaged() {
  topBar(damaged); screen('damaged', h('main.intro.single', h('div.panel', h('h1', L('The safe cannot be read', 'La cassaforte non si può leggere')), h('p.lead', L('The key file is damaged. If you have a backup you can restore it after erasing.', 'Il file delle chiavi è danneggiato. Se hai un backup puoi ripristinarlo dopo aver cancellato.')), h('div.stack', btn(L('Erase and start again', 'Cancella e ricomincia'), eraseSafe, 'danger')))));
}
export async function eraseSafe() {
  const word = L('ERASE', 'CANCELLA'); const ok = await sheet((close) => { const i = h('input', { type: 'text', placeholder: ' ', autocomplete: 'off', spellcheck: false }); const go = btn(L('Erase everything', 'Cancella tutto'), () => close(true), 'danger'); go.disabled = true; i.addEventListener('input', () => { go.disabled = i.value.trim() !== word; }); return [...heading(L('Erase the safe?', 'Cancellare la cassaforte?'), L('Every file, note and key is deleted from this computer. Without a backup nothing can be recovered.', 'Ogni file, nota e chiave viene eliminata da questo computer. Senza un backup non si recupera nulla.')), h('label.field', i, h('span', L(`Type ${word} to confirm`, `Scrivi ${word} per confermare`))), h('div.actions', btn(L('Cancel', 'Annulla'), () => close()), go)]; });
  if (ok) call('erase', word).catch(oops);
}

/** Backups: the first safe of this computer, or items added to the one that is open. */
export async function restoreBackup() {
  let b; try { b = await call('pickBackup'); } catch (e) { oops(e); return; } if (!b) return; const fresh = !app.state.exists; let result = null;
  await sheet((close) => {
    const p = passwordField(L('Master password of the backup', 'Password principale del backup')); const error = h('p.error', { role: 'alert' }); const go = btn(fresh ? L('Restore', 'Ripristina') : L('Add to this safe', 'Aggiungi a questa cassaforte'), null, 'main'); go.type = 'submit'; const cancel = btn(L('Cancel', 'Annulla'), () => close());
    return h('form', { onsubmit: async (e) => { e.preventDefault(); if (!p.input.value) return; for (const x of [p.input, go, cancel]) x.disabled = true; error.textContent = ''; try { result = await call('restore', p.input.value); close(); } catch (x) { for (const y of [p.input, go, cancel]) y.disabled = false; if (x.code !== 'auth') { close(); oops(x); return; } error.textContent = explain(x); p.input.select(); } } }, ...heading(L('Backup password', 'Password del backup'), L('The master password the safe had when the backup was made.', 'La password principale che aveva la cassaforte quando è stato fatto il backup.')), h('p.file-name', icon('backup', 18), b.name), p, error, h('div.actions', cancel, go));
  }, { dismiss: false });
  if (!result) { call('cancelRestore').catch(() => {}); return; }
  const n = result.count; toast(result.fresh ? `${n}${L(' restored.', ' ripristinati.')}` : n ? `${n}${L(' added.', ' aggiunti.')}` : L('Everything in the backup is already in the safe.', 'Tutto il contenuto del backup è già nella cassaforte.'));
  app.state = await call('state'); if (result.fresh) quickUnlock(); else enter();
}

// ------------------------------------------------------------------ progress of long jobs, events
const titles = { encrypting: ['Encrypting', 'Cifratura in corso'], checking: ['Checking the encrypted copies', 'Controllo delle copie cifrate'], copies: ['Saving copies', 'Salvataggio copie'], preparing: ['Preparing', 'Preparazione'], backup: ['Creating the backup', 'Creazione del backup'], reading: ['Reading the backup', 'Lettura del backup'], restoring: ['Restoring', 'Ripristino'] };
const running = new Map();
window.safe.on((name, d) => {
  if (name === 'job') {
    let j = running.get(d.id);
    if (d.end) { if (j) { clearTimeout(j.show); j.el.classList.add('gone'); setTimeout(() => j.el.remove(), 200); running.delete(d.id); } return; }
    if (!j) { const t = h('b'); const f = h('small'); const i = h('i'); const c = btn(L('Cancel', 'Annulla'), () => { c.disabled = true; c.textContent = L('Stopping…', 'Interruzione…'); call('cancel', d.id); }); const el = h('div.job', h('div.grow', t, f, h('div.progress', i)), c); j = { el, t, f, i, show: setTimeout(() => document.body.append(el), 250) }; running.set(d.id, j); }
    j.t.textContent = `${L(...(titles[d.title] || titles.preparing))} · ${Math.round((d.value || 0) * 100)}%`; j.f.textContent = d.name || ''; j.i.style.width = `${(d.value || 0) * 100}%`;
  } else if (name === 'added') dispatchEvent(new CustomEvent('added', { detail: d })); else if (name === 'backup' && !document.querySelector('.layer') && (app.state?.open || !app.state?.exists)) restoreBackup();
});
addEventListener('dragover', (e) => { e.preventDefault(); if (e.dataTransfer) e.dataTransfer.dropEffect = document.body.dataset.screen === 'home' ? 'copy' : 'none'; }); addEventListener('drop', (e) => e.preventDefault());
for (const e of ['pointermove', 'keydown', 'wheel']) { let last = 0; addEventListener(e, () => { if (Date.now() - last > 10000) { last = Date.now(); call('active').catch(() => {}); } }, { passive: true, capture: true }); }

call('state').then((s) => enter(s)).then(() => { document.body.dataset.ready = '1'; });
export { iconBtn, confirm };
