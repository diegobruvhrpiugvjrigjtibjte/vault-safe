// 3x3 pattern, drawn with the mouse, a finger or a pen. Dots 0-8, row by row, as on the phone.
import { app } from './kit.js';

export function createPattern({ size = 270, onStart, onDot, onDone }) {
  const c = document.createElement('canvas'); c.className = 'pattern'; c.style.width = `${size}px`; c.style.height = `${size}px`;
  let dots = []; let at = null; let down = false; let bad = false; let off = false; const cell = size / 3; const center = (i) => [(i % 3 + 0.5) * cell, (Math.floor(i / 3) + 0.5) * cell];
  function draw() {
    const k = devicePixelRatio || 1; c.width = size * k; c.height = size * k; const g = c.getContext('2d'); g.scale(k, k); const css = getComputedStyle(document.documentElement); const v = (n) => css.getPropertyValue(`--${n}`).trim(); const color = bad ? v('danger') : v('accent'); const hide = app.state?.settings.hidePattern && !bad;
    if (!hide && dots.length) { g.strokeStyle = color; g.globalAlpha = 0.55; g.lineWidth = 6; g.lineCap = 'round'; g.lineJoin = 'round'; g.beginPath(); dots.forEach((d, i) => g[i ? 'lineTo' : 'moveTo'](...center(d))); if (at && down) g.lineTo(...at); g.stroke(); g.globalAlpha = 1; }
    for (let i = 0; i < 9; i += 1) { const [x, y] = center(i); const on = !hide && dots.includes(i); if (on) { g.fillStyle = color; g.globalAlpha = 0.16; g.beginPath(); g.arc(x, y, cell * 0.3, 0, 7); g.fill(); g.globalAlpha = 1; } g.fillStyle = on ? color : v('muted'); g.beginPath(); g.arc(x, y, on ? 10 : 7, 0, 7); g.fill(); }
  }
  const add = (i) => { if (dots.includes(i)) return; const last = dots.at(-1); if (last !== undefined) { const m = (last + i) / 2; const dr = Math.abs(Math.floor(last / 3) - Math.floor(i / 3)); const dc = Math.abs(last % 3 - i % 3); if (dr % 2 === 0 && dc % 2 === 0 && !dots.includes(m)) { dots.push(m); onDot?.(m); } } dots.push(i); onDot?.(i); };
  const move = (e) => { const b = c.getBoundingClientRect(); for (const p of e.getCoalescedEvents?.().length ? e.getCoalescedEvents() : [e]) { at = [p.clientX - b.left, p.clientY - b.top]; for (let i = 0; i < 9; i += 1) { const [x, y] = center(i); if (Math.hypot(at[0] - x, at[1] - y) < cell * 0.32) add(i); } } draw(); };
  c.addEventListener('pointerdown', (e) => { if (off || e.button) return; c.setPointerCapture(e.pointerId); dots = []; bad = false; down = true; onStart?.(); move(e); });
  c.addEventListener('pointermove', (e) => { if (down) move(e); });
  const up = () => { if (!down) return; down = false; at = null; draw(); if (dots.length) onDone(dots.join('')); }; c.addEventListener('pointerup', up); c.addEventListener('pointercancel', () => { down = false; dots = []; draw(); });
  requestAnimationFrame(draw);
  return { el: c, draw, clear() { dots = []; bad = false; draw(); }, wrong() { bad = true; draw(); setTimeout(() => { if (bad) { dots = []; bad = false; draw(); } }, 900); }, enable(on) { off = !on; c.classList.toggle('off', off); } };
}
