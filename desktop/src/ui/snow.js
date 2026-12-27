/* Vault Semplice: snow that falls and settles on the buttons.
 * One file, no dependencies. The macOS/Linux app uses a copy of it
 * (VaultSemplice-Apps/desktop/src/snow.js): change both together.
 *
 *   const snow = VaultSnow.create({ root: () => element, selector: 'button', active: () => true });
 *   snow.set(true | false | null, season);   // null = follow the season
 *
 * "On" chosen during the season lasts until that season ends (season = seasonOf() at the time of the choice),
 * so the snow always turns itself off after the holidays; chosen at another time (season 0) it stays on.
 *
 * The canvas never receives clicks. With "reduce motion" the snow does not start on its own:
 * it falls only for people who turned it on by hand.
 */
(() => {
  'use strict';
  const COL = 3;          // width in px of one column of settled snow
  const CAP = 8;          // deepest layer in px
  const FRAME = 1000 / 31;
  const MAX_SHELVES = 70;

  /** Snow season: 1 December to 8 January, two weeks after Christmas. The year of its December, or 0 outside it. */
  function seasonOf(d = new Date()) { return d.getMonth() === 11 ? d.getFullYear() : d.getMonth() === 0 && d.getDate() <= 8 ? d.getFullYear() - 1 : 0; }
  const inSeason = (d) => seasonOf(d) !== 0;

  function create({ root, selector, active = () => true, zIndex = 60, dark }) {
    const calm = window.matchMedia('(prefers-reduced-motion: reduce)');
    const isDark = dark || (() => document.documentElement.dataset.theme === 'dark');
    let choice = null; let chosenIn = 0; let nextCheck = 0; let canvas = null; let g = null; let raf = 0; let last = 0; let nextScan = 0; let wind = 0;
    let W = 0; let H = 0; let flakes = []; let clumps = []; let shelves = new Map(); let parked = new Map(); let moved = true;

    const on = () => (choice === null || (choice && chosenIn && chosenIn !== seasonOf()) ? inSeason() && !calm.matches : choice);

    // ---------------------------------------------------------------- shelves (the buttons)
    const solid = (cs) => !/^(transparent|rgba\(\d+, \d+, \d+, 0\))$/.test(cs.backgroundColor) || cs.backgroundImage !== 'none'
      || (parseFloat(cs.borderTopWidth) > 0 && cs.borderTopStyle !== 'none' && !/(transparent|, 0\))$/.test(cs.borderTopColor));
    // The dashboard is drawn again after every change: the same button must keep its snow.
    const nameOf = (el) => `${el.className}|${(el.textContent || el.getAttribute('aria-label') || '').trim().slice(0, 40)}`;

    function scan() {
      const host = root(); const seen = new Set(); const count = new Map();
      for (const [el, s] of shelves) if (!el.isConnected) { if (s.h) parked.set(s.name, s.h); shelves.delete(el); }
      if (host) for (const el of host.querySelectorAll(selector)) {
        if (seen.size >= MAX_SHELVES) break;
        const r = el.getBoundingClientRect();
        if (r.width < 34 || r.height < 22 || r.bottom < 0 || r.top > H || r.right < 0 || r.left > W) continue;
        const cs = getComputedStyle(el);
        if (cs.visibility !== 'visible' || Number(cs.opacity) < 0.3 || !solid(cs)) continue;
        seen.add(el);
        const base = nameOf(el); const n = count.get(base) || 0; count.set(base, n + 1);
        const radius = Math.min(parseFloat(cs.borderTopLeftRadius) || 0, r.height / 2, r.width / 2);
        let s = shelves.get(el);
        if (!s) { s = { name: `${base}#${n}`, h: null, seed: shelves.size * 1.7 }; shelves.set(el, s); }
        s.radius = radius; s.live = true;
        const cols = Math.max(4, Math.floor((r.width - radius * 0.6) / COL));
        if (!s.h || s.h.length !== cols) {
          const old = s.h || parked.get(s.name); const h = new Float32Array(cols);
          if (old && old.length) for (let i = 0; i < cols; i++) h[i] = old[Math.min(old.length - 1, Math.floor((i * old.length) / cols))];
          s.h = h;
        }
      }
      for (const [el, s] of shelves) if (!seen.has(el)) { s.show = false; s.live = false; }
      if (parked.size > 200) parked = new Map([...parked].slice(-100));
      for (const el of seen) place(el, shelves.get(el), true);
    }

    /** Where the button is now, and whether something covers its top edge. */
    function place(el, s, test) {
      const r = el.getBoundingClientRect();
      s.x = r.left + s.radius * 0.3; s.y = r.top; s.w = r.width - s.radius * 0.6;
      if (!test) return;
      const cx = r.left + r.width / 2;
      if (cx < 0 || cx > W || r.top + 3 < 0 || r.top + 3 > H) { s.show = false; return; }
      const hit = document.elementFromPoint(cx, r.top + 3);
      s.show = !!hit && el.contains(hit);
    }

    /** Rounded corners: how far below the top edge the button surface is at this column. */
    function edge(s, i) {
      const r = s.radius; if (!r) return 0;
      const x = r * 0.3 + i * COL; const d = Math.min(x, s.w + r * 0.6 - x);
      return d >= r ? 0 : r - Math.sqrt(Math.max(0, r * r - (r - d) * (r - d)));
    }
    /** Deepest snow at this column: thinner at the ends, with gentle humps that differ from button to button. */
    const limit = (s, i) => CAP * Math.min(1, Math.sqrt((Math.min(i, s.h.length - 1 - i) + 0.1) / 5)) * (0.78 + 0.14 * Math.sin(i * 0.23 + s.seed) + 0.08 * Math.sin(i * 0.61 + s.seed * 2.3));

    function settle(s, i, volume) {
      const h = s.h; // a soft mound about 45 px wide
      for (let k = -8; k <= 8; k++) { const j = i + k; if (j >= 0 && j < h.length) h[j] = Math.min(limit(s, j), h[j] + (volume / COL) * 0.1 * Math.exp(-(k * k) / 32)); }
    }

    function shake(e) {
      const el = e.target instanceof Element ? e.target.closest(selector) : null; const s = el && shelves.get(el);
      if (!s || !s.show || !s.h) return;
      for (let i = 0; i < s.h.length; i += 2) {
        if (s.h[i] > 0.8 && clumps.length < 260) clumps.push({ x: s.x + i * COL, y: s.y - s.h[i] / 2, r: 0.8 + s.h[i] * 0.24, vx: (Math.random() - 0.5) * 1.6, vy: -0.6 - Math.random() * 0.9, life: 1 });
      }
      for (let i = 0; i < s.h.length; i++) s.h[i] *= 0.1;
    }

    // ---------------------------------------------------------------- flakes
    function flake(top) {
      const z = Math.random();
      return { x: Math.random() * (W + 80) - 40, y: top ? -6 - Math.random() * 40 : Math.random() * H, r: 0.9 + z * 2, v: 0.75 + z * 1.15, a: 0.45 + z * 0.45, p: Math.random() * 6.28, s: 0.2 + Math.random() * 0.5 };
    }
    function size() {
      const dpr = Math.min(2, window.devicePixelRatio || 1);
      W = canvas.clientWidth; H = canvas.clientHeight; // without the scroll bar
      canvas.width = Math.round(W * dpr); canvas.height = Math.round(H * dpr); g.setTransform(dpr, 0, 0, dpr, 0, 0);
      const n = Math.round(Math.max(26, Math.min(95, (W * H) / 14500)));
      while (flakes.length < n) flakes.push(flake(false)); flakes.length = n;
      moved = true;
    }

    function step(dt, now) {
      wind = Math.sin(now / 9000) * 0.35 + Math.sin(now / 3700) * 0.15;
      const live = []; for (const s of shelves.values()) if (s.show) live.push(s);
      for (const f of flakes) { // almost half of them pass in front of a button, so the lower ones get their share
        const y0 = f.y; f.p += 0.03 * dt; f.y += f.v * dt; f.x += (wind * f.v + Math.sin(f.p) * f.s * 0.6) * dt;
        let done = f.y > H + 6;
        for (const s of live) {
          if (f.x < s.x || f.x > s.x + s.w || f.y < s.y - CAP - 2 || y0 > s.y + s.radius) continue;
          const i = Math.min(s.h.length - 1, Math.floor((f.x - s.x) / COL)); const top = s.y + edge(s, i) - s.h[i];
          if (y0 <= top && f.y > top && Math.random() < 0.55) { settle(s, i, f.r * f.r * 12); done = true; break; }
        }
        if (done) Object.assign(f, flake(true));
      }
      for (const c of clumps) { c.vy += 0.16 * dt; c.x += c.vx * dt; c.y += c.vy * dt; c.life -= 0.016 * dt; }
      clumps = clumps.filter((c) => c.life > 0 && c.y < H + 8);
    }

    // ---------------------------------------------------------------- drawing
    function draw() {
      const night = isDark();
      g.clearRect(0, 0, W, H);
      g.fillStyle = night ? '#ffffff' : '#9fb4d4';
      for (const f of flakes) { g.globalAlpha = night ? f.a * 0.8 : f.a; g.beginPath(); g.arc(f.x, f.y, f.r, 0, 6.2832); g.fill(); }
      g.globalAlpha = 1;
      for (const s of shelves.values()) if (s.show && s.h) pile(s, night);
      for (const c of clumps) {
        g.globalAlpha = Math.min(1, c.life * 1.6); g.beginPath(); g.arc(c.x, c.y, c.r, 0, 6.2832); g.fillStyle = '#ffffff'; g.fill();
        if (!night) { g.strokeStyle = 'rgba(112, 142, 188, .55)'; g.lineWidth = 0.8; g.stroke(); }
      }
      g.globalAlpha = 1;
    }
    function pile(s, night) {
      const h = s.h; const n = h.length; let top = 0; for (let i = 0; i < n; i++) if (h[i] > top) top = h[i];
      if (top < 0.5) return;
      const X = (i) => s.x + i * COL + COL / 2; const Y = (i) => s.y + edge(s, i) - h[i];
      const foot = (i) => s.y + edge(s, i) + Math.min(1, h[i]);
      for (let from = 0; from < n; from++) { // only where there is snow
        if (h[from] < 0.35) continue;
        let to = from; while (to + 1 < n && h[to + 1] >= 0.35) to++;
        if (to > from) ridge(from, to); from = to;
      }
      function ridge(from, to) {
        g.beginPath(); g.moveTo(X(from), foot(from));
        g.lineTo(X(from), Y(from));
        for (let i = from + 1; i <= to; i++) g.quadraticCurveTo(X(i - 1), Y(i - 1), (X(i - 1) + X(i)) / 2, (Y(i - 1) + Y(i)) / 2);
        g.lineTo(X(to), Y(to)); g.lineTo(X(to), foot(to));
        if (!night) { g.strokeStyle = 'rgba(112, 142, 188, .6)'; g.lineWidth = 1; g.stroke(); }
        for (let i = to; i >= from; i--) g.lineTo(X(i), foot(i));
        g.closePath();
        const grad = g.createLinearGradient(0, s.y - top, 0, s.y + 2);
        grad.addColorStop(0, '#ffffff'); if (!night) grad.addColorStop(0.35, '#f1f6fd'); grad.addColorStop(1, night ? '#c3d2ea' : '#bfd2ee');
        g.fillStyle = grad; g.fill();
      }
    }

    // ---------------------------------------------------------------- loop
    function tick(now) {
      raf = requestAnimationFrame(tick);
      if (now - last < FRAME) return;
      if (now >= nextCheck) { nextCheck = now + 60000; if (!sync()) return; } // left open past the end of the season
      const dt = Math.min(3, (now - (last || now)) / 16.7); last = now;
      if (now >= nextScan) { nextScan = now + 350; scan(); moved = false; }
      else { for (const [el, s] of shelves) if (s.live && (s.show || moved)) place(el, s, moved); moved = false; }
      step(dt, now);
      draw();
    }
    const onMove = () => { moved = true; };
    function start() {
      if (canvas) return;
      canvas = document.createElement('canvas'); canvas.className = 'vs-snow'; canvas.setAttribute('aria-hidden', 'true');
      canvas.style.cssText = `position:fixed;inset:0;width:100%;height:100%;pointer-events:none;z-index:${zIndex}`;
      document.body.append(canvas); g = canvas.getContext('2d'); size(); last = 0; nextScan = 0;
      window.addEventListener('resize', size); document.addEventListener('scroll', onMove, { capture: true, passive: true });
      document.addEventListener('pointerdown', shake, true);
      raf = requestAnimationFrame(tick);
    }
    function stop(forget) {
      if (!canvas) return;
      cancelAnimationFrame(raf); canvas.remove(); canvas = null; g = null; flakes = []; clumps = [];
      for (const s of shelves.values()) if (s.h) parked.set(s.name, s.h);
      shelves = new Map(); if (forget) parked = new Map();
      window.removeEventListener('resize', size); document.removeEventListener('scroll', onMove, { capture: true });
      document.removeEventListener('pointerdown', shake, true);
    }
    /** Call it when the page, the setting or the visibility of the root changes. */
    function sync() { const run = on() && active(); if (run) start(); else stop(!on()); return run; }
    calm.addEventListener('change', sync);

    return {
      /** season: what seasonOf() gave when the choice was made. Choices saved before this existed are from the first season, 2026. */
      set(v, season = 2026) { choice = v === true || v === false ? v : null; chosenIn = season; return sync(); },
      enabled: on, sync,
      /** For the tests: buttons with snow and deepest layer. */
      state() { let n = 0; let deep = 0; for (const s of shelves.values()) if (s.show && s.h) { const m = Math.max(...s.h); if (m > 0.5) n++; if (m > deep) deep = m; } return { running: !!canvas, flakes: flakes.length, covered: n, deep }; },
    };
  }
  globalThis.VaultSnow = { create, inSeason, seasonOf };
})();
