// The dial of the safe: turns at every digit, spins while the keys are being computed, opens or shakes. Same as DialView.java.
import { calm } from './kit.js';

const rgb = (hex) => [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16));
const blend = (a, b, t) => { const x = rgb(a); const y = rgb(b); const k = Math.max(0, Math.min(1, t)); return `#${x.map((v, i) => Math.round(v + (y[i] - v) * k).toString(16).padStart(2, '0')).join('')}`; };
const slow = (t) => 1 - (1 - t) ** 4;

export function createDial(size = 240) {
  const canvas = document.createElement('canvas'); canvas.className = 'dial'; canvas.setAttribute('aria-hidden', 'true'); canvas.style.width = `${size}px`; canvas.style.height = `${size}px`;
  let angle = 0; let open = 0; let red = 0; let shift = 0; let busy = false; let raf = 0; let run = 0; let clockwise = true;

  function draw() {
    const k = devicePixelRatio || 1; const px = Math.round(size * k); if (canvas.width !== px) { canvas.width = px; canvas.height = px; }
    const css = getComputedStyle(document.documentElement); const c = (n) => css.getPropertyValue(`--${n}`).trim(); const g = canvas.getContext('2d');
    const [surface, text, muted, line, accent, ok, danger] = ['surface', 'text', 'muted', 'line', 'accent', 'ok', 'danger'].map(c);
    g.setTransform(k, 0, 0, k, 0, 0); g.clearRect(0, 0, size, size); g.translate(size / 2 + shift, size / 2); const r = size / 2 - size * 0.06;
    const circle = (x, y, q) => { g.beginPath(); g.arc(x, y, q, 0, Math.PI * 2); }; const seg = (x1, y1, x2, y2) => { g.beginPath(); g.moveTo(x1, y1); g.lineTo(x2, y2); g.stroke(); };
    const tint = (base) => blend(blend(base, ok, open), danger, red);
    g.fillStyle = surface; circle(0, 0, r); g.fill(); g.strokeStyle = tint(line); g.lineWidth = r * 0.045; g.stroke();
    const p = r * 0.075; g.fillStyle = tint(accent); g.beginPath(); g.moveTo(-p, -r - p * 1.5); g.lineTo(p, -r - p * 1.5); g.lineTo(0, -r + p * 0.6); g.closePath(); g.fill();
    g.save(); g.rotate(angle * Math.PI / 180); const outer = r * 0.9; g.textAlign = 'center'; g.font = `500 ${r * 0.105}px Inter, sans-serif`;
    for (let i = 0; i < 100; i += 1) {
      const major = i % 10 === 0; const len = major ? r * 0.11 : i % 5 === 0 ? r * 0.075 : r * 0.045; g.strokeStyle = major ? text : muted; g.lineWidth = major ? r * 0.022 : r * 0.012; seg(0, -outer, 0, -outer + len);
      if (major) { g.fillStyle = muted; g.fillText(String(i), 0, -outer + len + r * 0.13); } g.rotate(3.6 * Math.PI / 180);
    }
    g.restore();
    const kr = r * 0.46; g.fillStyle = blend(surface, text, 0.04); circle(0, 0, kr); g.fill(); g.lineWidth = r * 0.02; g.strokeStyle = line; g.stroke();
    g.save(); g.rotate(angle * Math.PI / 180); g.strokeStyle = blend(line, muted, 0.5); for (let i = 0; i < 24; i += 1) { seg(0, -kr + r * 0.03, 0, -kr + r * 0.09); g.rotate(Math.PI / 12); } g.restore();
    const l = kr * 0.42; const lock = tint(text); const top = -l * 0.15; g.fillStyle = lock; g.beginPath(); g.roundRect(-l * 0.8, top, l * 1.6, l * 1.1, l * 0.18); g.fill();
    const lift = open * l * 0.45; const sw = l * 0.5; const arch = top - l * 0.95 - lift; g.strokeStyle = lock; g.lineWidth = l * 0.22; g.lineCap = 'round';
    g.beginPath(); g.moveTo(-sw, top - lift); g.lineTo(-sw, arch + sw); g.arc(0, arch + sw, sw, Math.PI, 0); g.lineTo(sw, top); g.stroke(); g.lineCap = 'butt';
    g.fillStyle = surface; circle(0, top + l * 0.42, l * 0.13); g.fill();
  }
  /** step(0..1); a new animation replaces the one running. */
  function animate(ms, step) {
    cancelAnimationFrame(raf); run += 1; const me = run; if (calm()) ms = 1;
    return new Promise((end) => { const start = performance.now(); const frame = (now) => { if (me !== run) { end(); return; } const t = Math.min(1, Math.max(0, (now - start) / ms)); step(t); draw(); if (t < 1) raf = requestAnimationFrame(frame); else end(); }; raf = requestAnimationFrame(frame); });
  }
  const look = () => { if (canvas.isConnected) draw(); else removeEventListener('look', look); }; // colours changed
  setTimeout(() => addEventListener('look', look), 60);
  const turn = (to, ms) => { const from = angle; return animate(ms, (t) => { angle = from + (to - from) * slow(t); }); };
  return {
    el: canvas, draw,
    intro() { angle = 120; const back = (t) => { const s = 0.8; const q = t - 1; return q * q * ((s + 1) * q + s) + 1; }; return animate(900, (t) => { angle = 120 * (1 - back(t)); }); },
    digit(n) { if (busy) return; const target = -n * 36; let d = target - (angle % 360); if (clockwise && d > 0) d -= 360; if (!clockwise && d < 0) d += 360; if (Math.abs(d) < 20) d += clockwise ? -360 : 360; clockwise = !clockwise; turn(angle + d, 420); },
    nudge(d) { if (!busy) turn(angle + d, 260); },
    busy(on) { if (busy === on) return; busy = on; if (!on) { run += 1; cancelAnimationFrame(raf); draw(); return; } cancelAnimationFrame(raf); run += 1; const me = run; let last = performance.now(); const speed = calm() ? 0.04 : 0.225; const spin = (now) => { if (me !== run) return; angle -= (now - last) * speed; last = now; draw(); raf = requestAnimationFrame(spin); }; raf = requestAnimationFrame(spin); },
    shake() { busy = false; return animate(520, (f) => { shift = Math.sin(f * Math.PI * 7) * (1 - f) * size * 0.05; red = f < 0.15 ? f / 0.15 : Math.max(0, 1 - (f - 0.15) / 0.85); }).then(() => { shift = 0; red = 0; }); },
    unlock() { busy = false; const from = angle; return animate(620, (t) => { angle = from + 540 * slow(t); open = Math.min(1, t * 1.6); }); },
  };
}
