// Building blocks of the interface: elements, texts, icons, sheets, messages.
import { ICONS } from './icons.js';

export const app = { state: null }; // last answer of call('state')
export const L = (en, it) => (app.state?.settings.lang === 'it' ? it : en);
export const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
export const calm = () => matchMedia('(prefers-reduced-motion: reduce)').matches;

export class CallError extends Error { constructor(e) { super(e.code); this.code = e.code; this.data = e.data || {}; } }
export async function call(name, ...args) { const r = await window.safe.call(name, ...args); if (r.error) throw new CallError(r.error); return r.value; }

/** h('button.btn.main', { onclick }, 'text', child, [children]) */
export function h(tag, props, ...children) {
  const [name, ...cls] = tag.split('.'); const e = document.createElement(name || 'div'); if (cls.length) e.className = cls.join(' ');
  if (props && (typeof props !== 'object' || props instanceof Node || Array.isArray(props))) { children.unshift(props); props = null; }
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
    else if (k === 'style') Object.assign(e.style, v);
    else if (k === 'class') e.className += ` ${v}`;
    else if (k in e && !['list', 'type', 'role'].includes(k)) e[k] = v;
    else e.setAttribute(k, v === true ? '' : v);
  }
  e.append(...children.flat(3).filter((c) => c !== null && c !== undefined && c !== false)); return e;
}
export function icon(name, size = 20) {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('width', size); s.setAttribute('height', size); s.setAttribute('fill', 'currentColor'); s.setAttribute('aria-hidden', 'true');
  s.innerHTML = ICONS[name] || ''; return s; // fixed drawings, never data
}
export const btn = (text, onclick, kind = '', ico) => h(`button.btn${kind ? `.${kind}` : ''}`, { type: 'button', onclick }, ico && icon(ico), text);
export const iconBtn = (name, label, onclick, cls = '') => h('button.icon-btn', { type: 'button', title: label, 'aria-label': label, class: cls, onclick }, icon(name, 21));

export function bytes(n) { const u = ['B', 'KB', 'MB', 'GB', 'TB']; let i = 0; let v = n; while (v >= 1000 && i < 4) { v /= 1000; i += 1; } return `${i && v < 100 ? v.toLocaleString(L('en', 'it'), { maximumFractionDigits: 1 }) : Math.round(v).toLocaleString(L('en', 'it'))} ${u[i]}`; }
export const date = (t) => new Date(t).toLocaleString(L('en-GB', 'it-IT'), { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
export function clock(ms) { const s = Math.max(0, Math.round(ms / 1000)); const m = Math.floor(s / 60); const hh = Math.floor(m / 60); const p = (x) => String(x).padStart(2, '0'); return hh ? `${hh}:${p(m % 60)}:${p(s % 60)}` : `${m}:${p(s % 60)}`; }
export const plural = (n, en1, enN, it1, itN) => `${n.toLocaleString(L('en', 'it'))} ${n === 1 ? L(en1, it1) : L(enN, itN)}`;

export function toast(text, kind = '') {
  const e = h('div.toast', { class: kind }, icon(kind === 'bad' ? 'warning' : 'check_circle', 19), h('span', text)); const box = document.getElementById('toasts');
  while (box.children.length > 2) box.firstChild.remove(); box.append(e); setTimeout(() => { e.classList.add('gone'); setTimeout(() => e.remove(), 260); }, kind === 'bad' ? 6500 : 3400);
}

/** A sheet in the middle of the window. build(close) returns its content. Resolves with the value given to close. */
export function sheet(build, { wide = false, dismiss = true, cls = '' } = {}) {
  return new Promise((resolve) => {
    const before = document.activeElement; let over = false;
    const close = (value) => { if (over) return; over = true; removeEventListener('keydown', key, true); layer.classList.add('gone'); setTimeout(() => layer.remove(), 180); before?.focus?.({ preventScroll: true }); resolve(value); };
    const key = (e) => {
      if (document.getElementById('layers').lastElementChild !== layer) return;
      if (e.key === 'Escape' && dismiss) { e.stopPropagation(); e.preventDefault(); close(undefined); }
      if (e.key === 'Tab') { const f = [...box.querySelectorAll('button:not(:disabled),input,select,textarea,[tabindex="0"]')].filter((x) => x.offsetParent); if (!f.length) return; const i = f.indexOf(document.activeElement); if (e.shiftKey ? i <= 0 : i === f.length - 1) { e.preventDefault(); f[e.shiftKey ? f.length - 1 : 0].focus(); } else if (i < 0) { e.preventDefault(); f[0].focus(); } }
    };
    const box = h('div.sheet', { class: `${wide ? 'wide ' : ''}${cls}`, role: 'dialog', 'aria-modal': 'true' }); const layer = h('div.layer', { onpointerdown: (e) => { if (e.target === layer && dismiss) close(undefined); } }, box);
    box.append(...[build(close)].flat().filter(Boolean)); document.getElementById('layers').append(layer); addEventListener('keydown', key, true);
    if (box.querySelector('.pin')) { box.tabIndex = -1; box.style.outline = 'none'; }
    (box.querySelector('[autofocus]') || (box.querySelector('.pin') && box) || box.querySelector('input,textarea') || box.querySelector('button.main') || box.querySelector('button'))?.focus({ preventScroll: true });
  });
}
export const heading = (title, text) => [h('h2', title), text && h('p.muted', text)];
export function confirm({ title, text, yes, no = L('Cancel', 'Annulla'), danger = false }) {
  return sheet((close) => [...heading(title, text), h('div.actions', btn(no, () => close(false)), btn(yes, () => close(true), danger ? 'danger' : 'main'))]).then(Boolean);
}
/** rows: [icon, title, note, action, danger]. The sheet closes, then the action runs. */
export async function options(title, text, rows) {
  const run = await sheet((close) => [...heading(title, text), h('div.rows', rows.filter(Boolean).map(([ico, name, note, action, danger]) => h('button.row', { type: 'button', class: danger ? 'danger' : '', onclick: () => close(action) }, h('span.badge', icon(ico)), h('span.grow', h('b', name), note && h('small', note)), icon('chevron', 18))))]);
  return run?.();
}
/** Menu at a point (right button) or under a button. */
export function menu(x, y, rows) {
  document.querySelector('.menu')?.remove(); const close = () => { m.remove(); removeEventListener('pointerdown', out, true); removeEventListener('keydown', key, true); removeEventListener('blur', close); }; const out = (e) => { if (!m.contains(e.target)) close(); };
  const key = (e) => { const f = [...m.querySelectorAll('button')]; const i = f.indexOf(document.activeElement); if (e.key === 'Escape') { e.stopPropagation(); close(); } else if (e.key === 'ArrowDown' || e.key === 'ArrowUp') { e.preventDefault(); f[(i + (e.key === 'ArrowDown' ? 1 : f.length - 1 + (i < 0 ? 1 : 0))) % f.length].focus(); } };
  const m = h('div.menu', { role: 'menu' }, rows.filter(Boolean).map((r) => (r === '-' ? h('hr') : h('button', { type: 'button', role: 'menuitem', class: r[3] || '', onclick: () => { close(); r[2](); } }, icon(r[0], 18), h('span', r[1])))));
  document.body.append(m); const b = m.getBoundingClientRect(); m.style.left = `${Math.max(8, Math.min(x, innerWidth - b.width - 8))}px`; m.style.top = `${Math.max(8, Math.min(y, innerHeight - b.height - 8))}px`;
  addEventListener('pointerdown', out, true); addEventListener('keydown', key, true); addEventListener('blur', close);
}
export function menuUnder(el, rows) { const b = el.getBoundingClientRect(); menu(b.left, b.bottom + 6, rows); }

/** Password field with the button that shows it. */
export function passwordField(label, props = {}) {
  const input = h('input', { type: 'password', autocomplete: 'off', spellcheck: false, placeholder: ' ', maxLength: 1024, ...props }); const eye = iconBtn('eye', L('Show', 'Mostra'), () => { const on = input.type === 'password'; input.type = on ? 'text' : 'password'; eye.replaceChildren(icon(on ? 'eye_off' : 'eye', 20)); input.focus(); });
  const e = h('label.field', input, h('span', label), eye); e.input = input; return e;
}
export function textField(label, value = '', props = {}) { const input = h('input', { type: 'text', value, placeholder: ' ', spellcheck: false, maxLength: 180, ...props }); const e = h('label.field', input, h('span', label)); e.input = input; return e; }
export function strength(p) {
  const n = [...p].length; const sets = [/[a-zà-ÿ]/, /[A-ZÀ-Ý]/, /\d/, /[^\p{L}\d]/u].filter((r) => r.test(p)).length; const variety = new Set(p.toLowerCase()).size;
  const common = /^(.)\1+$|12345|qwerty|password|abcdef|iloveyou/i.test(p); let score = n < 10 ? 0 : common || variety < 5 ? 1 : n >= 20 && variety >= 9 ? 4 : n >= 14 && (sets >= 2 || n >= 17) ? 3 : sets >= 3 ? 3 : 2; if (n >= 16 && sets >= 3 && !common) score = 4;
  return score;
}
export function meter(input) {
  const names = [L('Too short', 'Troppo corta'), L('Weak', 'Debole'), L('Fair', 'Discreta'), L('Good', 'Buona'), L('Strong', 'Forte')]; const bar = h('i'); const text = h('span'); const e = h('div.meter', h('div', bar), text);
  const show = () => { const s = strength(input.value); e.dataset.level = input.value ? s : ''; text.textContent = input.value ? names[s] : ''; }; input.addEventListener('input', show); show(); return e;
}
export function toggle(on, change, label) { const e = h('button.toggle', { type: 'button', role: 'switch', 'aria-checked': String(on), 'aria-label': label, onclick: async () => { const next = e.getAttribute('aria-checked') !== 'true'; e.setAttribute('aria-checked', String(next)); if (await change(next) === false) e.setAttribute('aria-checked', String(!next)); } }, h('i')); return e; }
export function segments(values, current, change) { const e = h('div.segments', { role: 'group' }, values.map(([v, name]) => h('button', { type: 'button', 'aria-pressed': String(v === current), onclick: (ev) => { for (const b of e.children) b.setAttribute('aria-pressed', String(b === ev.currentTarget)); change(v); } }, name))); return e; }

/** What to say for an error. Empty for the ones the person already knows about (cancelled, locked). */
export function explain(e) {
  switch (e?.code) {
    case 'cancelled': case 'bioCancelled': case 'locked': return '';
    case 'ENOSPC': return L('There is not enough free space on the disk.', 'Non c\'è abbastanza spazio libero sul disco.');
    case 'EACCES': case 'EPERM': case 'EROFS': return L('The system did not allow this. Choose another folder.', 'Il sistema non lo ha permesso. Scegli un\'altra cartella.');
    case 'EBUSY': return L('Another program is using this file.', 'Un altro programma sta usando questo file.');
    case 'tooLarge': return L('This file is too large for this. The limit for .vault files is 200 MB.', 'Questo file è troppo grande. Il limite per i file .vault è 200 MB.');
    case 'coreLock': return L('Core Lock files open in the Vault Semplice app, with the recovery document.', 'I file Core Lock si aprono nell\'app Vault Semplice, con il documento di recupero.');
    case 'notVault': return L('This is not a Vault Semplice file (.vault).', 'Questo non è un file Vault Semplice (.vault).');
    case 'notKey': return L('This is not a valid Vault Semplice public key.', 'Questa non è una chiave pubblica Vault Semplice valida.');
    case 'keyMismatch': return L('This private key is not the one the file was made for.', 'Questa chiave privata non è quella per cui è stato creato il file.');
    case 'expired': return L('This vault has expired.', 'Questo vault è scaduto.');
    case 'notBackup': case 'invalid': return L('This is not a Vault Safe backup, or it is damaged.', 'Questo non è un backup di Vault Safe, oppure è danneggiato.');
    case 'auth': return L('Wrong password.', 'Password sbagliata.');
    case 'risky': return L('Programs, scripts and web pages are not opened from here. Save a copy outside, if you trust it.', 'Programmi, script e pagine web non si aprono da qui. Salva una copia fuori, se ti fidi.');
    case 'noApp': return L('No app on this computer opens this file.', 'Nessuna app del computer apre questo file.');
    case 'noDevice': return L('The protected key of this computer is not available. Use the master password.', 'La chiave protetta di questo computer non è disponibile. Usa la password principale.');
    case 'bioBusy': return L('Too many tries. Wait a little, or use another way in.', 'Troppi tentativi. Aspetta un po\' o usa un altro accesso.');
    case 'bioUnavailable': return bioText().off;
    default: return L('Something went wrong. Nothing was lost.', 'Qualcosa non ha funzionato. Non si è perso nulla.');
  }
}
export const oops = (e) => { const t = explain(e); if (t) toast(t, 'bad'); };
export function bioText() {
  const hello = app.state?.bioKind === 'hello';
  return {
    name: hello ? 'Windows Hello' : 'Touch ID',
    note: hello ? L('Face, fingerprint or the PIN of Windows', 'Volto, impronta o PIN di Windows') : L('Fastest: one touch', 'Il più veloce: un tocco'),
    off: hello ? L('Windows Hello is not ready. Set it up in Windows Settings, Accounts, Sign-in options.', 'Windows Hello non è pronto. Configuralo in Impostazioni di Windows, Account, Opzioni di accesso.') : L('Touch ID is not available on this Mac, or no fingerprint is set in System Settings.', 'Touch ID non è disponibile su questo Mac, oppure non c\'è un\'impronta nelle Impostazioni di Sistema.'),
  };
}
