/* Пиксельная звезда-донат и её звуки. Всё своё: рисуется и синтезируется кодом, без файлов.
   Star(canvas).play(ступень, секунд) — падение, удар, парение, рассыпание. ступень 0–3 (меньше 50, 50+, 250+, 1000+ звёзд или столько же в деньгах). */
(function () {
  'use strict';
  const RAMP = ['#fff8d6', '#ffe07d', '#ffd34d', '#e8a11c', '#a4620f', '#4a2606'];
  const tier = (usd) => (usd >= 12 ? 3 : usd >= 3 ? 2 : usd >= 0.6 ? 1 : 0);   // как tier() в server/donate.js
  function Star(cv) {
    const W = cv.width, H = cv.height, g = cv.getContext('2d'), CX = W / 2, CY = H * 0.52;
    let P = [], raf = 0, stop = null;
    const px = (x, y, s, c) => { g.fillStyle = c; g.fillRect(Math.round(x), Math.round(y), s, s); };
    const bit = (x, y, vx, vy, life, s, c, gr) => { if (P.length < 900) P.push({ x, y, vx, vy, l: life, L: life, s, c, gr: gr == null ? 60 : gr }); };
    // объёмная звезда: каждая из 10 граней своего тона, spin — поворот вокруг вертикали
    function star(x, y, r, spin, tilt) {
      const k = Math.cos(spin), w = Math.max(0.14, Math.abs(k)), th = Math.max(1, Math.round(r * 0.17 * Math.abs(Math.sin(spin)) + 1));
      const pt = []; for (let i = 0; i < 10; i++) { const a = -Math.PI / 2 + tilt + i * Math.PI / 5, q = i % 2 ? r * 0.47 : r; pt.push([Math.cos(a) * q * w, Math.sin(a) * q]); }
      const fill = (ox, face) => {
        for (let i = 0; i < 10; i++) {
          const a = pt[i], b = pt[(i + 1) % 10], D = a[0] * b[1] - a[1] * b[0]; if (Math.abs(D) < 0.01) continue;
          const lit = face ? 1 + (i % 2 ? 2 : 0) + (b[1] + a[1] > r * 0.35 ? 1 : 0) - (a[1] + b[1] < -r * 0.7 ? 1 : 0) : 4;
          g.fillStyle = RAMP[Math.max(0, Math.min(5, lit))];
          const x0 = Math.floor(Math.min(0, a[0], b[0])), x1 = Math.ceil(Math.max(0, a[0], b[0])), y0 = Math.floor(Math.min(0, a[1], b[1])), y1 = Math.ceil(Math.max(0, a[1], b[1]));
          for (let yy = y0; yy <= y1; yy++) for (let xx = x0; xx <= x1; xx++) {
            const u = (xx * b[1] - yy * b[0]) / D, v = (a[0] * yy - a[1] * xx) / D;
            if (u >= -0.02 && v >= -0.02 && u + v <= 1.02) g.fillRect(Math.round(x + ox + xx), Math.round(y + yy), 1, 1);
          }
        }
      };
      for (let t = th; t > 0; t--) fill(k >= 0 ? t : -t, false);
      fill(0, true);
    }
    function tick(dt) {
      P = P.filter((p) => (p.l -= dt) > 0 && p.y < H + 4);
      for (const p of P) { p.vy += p.gr * dt; p.x += p.vx * dt; p.y += p.vy * dt; const f = p.l / p.L; px(p.x, p.y, f < 0.3 ? 1 : p.s, p.c || RAMP[Math.min(5, Math.floor((1 - f) * 5))]); }
    }
    const boom = (n, pow, s) => { for (let i = 0; i < n; i++) { const a = Math.random() * 6.283, v = pow * (0.3 + Math.random()); bit(CX, CY, Math.cos(a) * v, Math.sin(a) * v - 14, 0.5 + Math.random() * 0.8, 1 + (Math.random() * s | 0)); } };
    this.clear = () => { cancelAnimationFrame(raf); raf = 0; P = []; g.clearRect(0, 0, W, H); if (stop) { const f = stop; stop = null; f(); } };
    // один кадр покоя — для страницы доната
    this.still = (T, t) => { g.clearRect(0, 0, W, H); star(CX, CY + Math.sin(t * 2) * 2, H * (0.2 + T * 0.055), Math.sin(t * 1.1) * 0.85, 0); if (Math.random() < 0.05 + T * 0.09) { const a = Math.random() * 6.283, d = H * 0.34; bit(CX + Math.cos(a) * d, CY + Math.sin(a) * d * 0.8, 0, -7, 0.9, 1, null, 0); } tick(1 / 60); };
    this.play = (T, secs) => new Promise((done) => {
      this.clear(); stop = done;
      const R = H * (0.22 + T * 0.05), FALL = 0.55, END = Math.max(3, secs), t0 = performance.now(); let last = t0, hit = false, burst = false, rain = 0;
      const frame = (nowT) => {
        const t = (nowT - t0) / 1000, dt = Math.min(0.05, (nowT - last) / 1000); last = nowT;
        g.clearRect(0, 0, W, H); g.save();
        if (t < FALL) {
          const k = t / FALL, e = k * k, x = CX + (1 - e) * W * 0.36, y = -R + (CY + R) * e;
          for (let i = 0; i < 4 + T * 2; i++) bit(x + (Math.random() - 0.5) * R, y - Math.random() * R, 26 + Math.random() * 20, -40 - Math.random() * 30, 0.35 + Math.random() * 0.3, 2, null, 0);
          tick(dt); star(x, y, R * 0.8, t * 16, t * 9);
        } else if (t < END) {
          if (!hit) { hit = true; boom(60 + T * 55, 70 + T * 26, 2 + (T > 1 ? 1 : 0)); }
          const a = t - FALL;
          if (T >= 2 && a < 6) g.translate(Math.round(Math.sin(a * 90) * 4 * Math.exp(-a * 6)), Math.round(Math.cos(a * 77) * 3 * Math.exp(-a * 6)));
          if (T >= 3) { g.fillStyle = 'rgba(255,211,77,.20)'; for (let i = 0; i < 10; i++) { const q = a * 0.35 + i * 0.6283; for (let d = R * 1.15; d < R * 1.15 + Math.min(1, a * 3) * H * 0.34; d += 2) { const s = 1 + Math.floor(d / 16); g.fillRect(Math.round(CX + Math.cos(q) * d), Math.round(CY + Math.sin(q) * d), s, s); } } }
          if (a < 0.45) { const r = R + a * H * 1.5; g.fillStyle = a < 0.15 ? RAMP[0] : RAMP[2]; for (let i = 0; i < 90; i++) { const q = i / 90 * 6.283; g.fillRect(Math.round(CX + Math.cos(q) * r), Math.round(CY + Math.sin(q) * r * 0.6), 2, 1); } }
          rain += dt * (T === 0 ? 0 : T === 1 ? 4 : T === 2 ? 16 : 34);
          while (rain > 1) { rain--; bit(Math.random() * W, -3, 0, 22 + Math.random() * 26, 3.4, 1 + (Math.random() < 0.4 ? 1 : 0), RAMP[Math.random() * 4 | 0], 6); }
          tick(dt);
          const sq = Math.exp(-a * 5) * Math.sin(a * 22) * 0.18;
          star(CX, CY + Math.sin(a * 2.2) * 2.4, R * (1 + sq), a < 0.7 ? a / 0.7 * 6.283 : Math.sin((a - 0.7) * 1.5) * 0.85, 0);
          if (Math.random() < 0.12 + T * 0.1) { const q = Math.random() * 6.283; bit(CX + Math.cos(q) * R * 1.35, CY + Math.sin(q) * R * 1.2, 0, -8, 0.8, 1, null, 0); }
        } else {
          if (!burst) { burst = true; boom(90 + T * 40, 55, 3); }
          tick(dt);
          if (t > END + 1.1) { g.restore(); this.clear(); return; }
        }
        g.restore(); raf = requestAnimationFrame(frame);
      };
      raf = requestAnimationFrame(frame);
    });
  }
  /* ---------- звук: 8-битный синтез ---------- */
  let ac = null;
  const audio = () => { if (!ac) { const C = window.AudioContext || window.webkitAudioContext; if (C) ac = new C(); } if (ac && ac.state === 'suspended') ac.resume().catch(() => {}); return ac; };
  function sound(T, vol) {
    const a = audio(); if (!a || !(vol > 0)) return;
    const t = a.currentTime + 0.03, out = a.createGain(), cmp = a.createDynamicsCompressor(); out.gain.value = Math.pow(vol / 100, 1.6) * 0.8; out.connect(cmp).connect(a.destination);
    const note = (f, at, len, type, v, to) => { const o = a.createOscillator(), e = a.createGain(); o.type = type; o.frequency.setValueAtTime(f, t + at); if (to) o.frequency.exponentialRampToValueAtTime(to, t + at + len); e.gain.setValueAtTime(0.0001, t + at); e.gain.linearRampToValueAtTime(v, t + at + 0.008); e.gain.exponentialRampToValueAtTime(0.0001, t + at + len); o.connect(e).connect(out); o.start(t + at); o.stop(t + at + len + 0.05); };
    const noise = (at, len, f0, f1, v) => { const n = a.createBufferSource(), b = a.createBuffer(1, Math.ceil(a.sampleRate * len), a.sampleRate), d = b.getChannelData(0), F = a.createBiquadFilter(), e = a.createGain(); for (let i = 0; i < d.length; i++) d[i] = Math.random() * 2 - 1; n.buffer = b; F.type = 'bandpass'; F.Q.value = 1.2; F.frequency.setValueAtTime(f0, t + at); F.frequency.exponentialRampToValueAtTime(f1, t + at + len); e.gain.setValueAtTime(0.0001, t + at); e.gain.linearRampToValueAtTime(v, t + at + len * 0.6); e.gain.exponentialRampToValueAtTime(0.0001, t + at + len); n.connect(F).connect(e).connect(out); n.start(t + at); };
    noise(0, 0.55, 3200, 500, 0.5); note(1500, 0, 0.52, 'triangle', 0.18, 240);          // падает
    note(150, 0.55, 0.32, 'triangle', 0.9, 42); noise(0.55, 0.16, 900, 200, 0.7);          // удар
    const seq = [[76, 83], [71, 76, 79, 83], [67, 71, 76, 79, 83, 88], [64, 67, 71, 76, 79, 83, 88, 91]][T], hz = (m) => 440 * Math.pow(2, (m - 69) / 12);
    seq.forEach((m, i) => { note(hz(m), 0.66 + i * 0.075, 0.34, 'square', 0.13); note(hz(m) * 2.003, 0.66 + i * 0.075, 0.2, 'triangle', 0.1); });
    const e = 0.66 + seq.length * 0.075;
    if (T >= 2) [64, 71, 76, 80].forEach((m) => note(hz(m), e, 1.5, 'triangle', 0.16));
    if (T >= 3) [52, 59, 68, 76, 83].forEach((m) => { note(hz(m), e + 0.55, 2.2, 'square', 0.05); note(hz(m), e + 0.55, 2.2, 'triangle', 0.15); });
  }
  window.DonFX = { Star, sound, audio, tier };
})();
