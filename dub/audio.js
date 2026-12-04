/* «Дубляж» / «Минусовка» — обработка звука (общая): сдвиг высоты, цепочка голоса, лимитер, WAV, растяжение без смены высоты (WSOLA), поиск речи. */
(() => {
'use strict';
function pitch(src, p) {   // гранулярный сдвиг высоты без изменения длины (зёрна 46 мс, перекрытие ×4)
  const G = 2048, H = 512, out = new Float32Array(src.length), w = new Float32Array(G); for (let i = 0; i < G; i++) w[i] = .5 - .5 * Math.cos(2 * Math.PI * i / G);
  for (let o = 0; o + G < src.length; o += H) for (let i = 0; i < G; i++) { const s = o + i * p - (p - 1) * G / 2, j = Math.floor(s), f = s - j; if (j >= 0 && j + 1 < src.length) out[o + i] += (src[j] * (1 - f) + src[j + 1] * f) * w[i] * .5; }
  return out;
}
// цепочка реплики: края без щелчков → «студийный голос» (срез гула, лёгкий подъём разборчивости, компрессор, ровная громкость) → эффект → «атмосфера» (короткая комната)
function prep(src, r) {
  const d = new Float32Array(src); const f = Math.min(d.length / 2, Math.round(r * .012)); for (let i = 0; i < f; i++) { const k = i / f; d[i] *= k; d[d.length - 1 - i] *= k; }   // 12 мс — без щелчка на стыке
  return d;
}
// 4 дек: тихий шум комнаты между словами (компрессор его поднимал — «бубнит», как под водой) опускаем на −20 дБ. Порог — по тишине самого дубля
function gate(d, r) {
  const F = Math.round(r * .01), n = Math.floor(d.length / F); if (n < 10) return d; const e = new Float32Array(n);
  for (let k = 0; k < n; k++) { let s = 0; for (let i = k * F; i < (k + 1) * F; i++) s += d[i] * d[i]; e[k] = Math.sqrt(s / F); }
  const so = Array.from(e).sort((a, b) => a - b), floor = so[Math.floor(n * .1)], peak = so[n - 1], th = Math.max(floor * 3, peak * .03);
  const out = new Float32Array(d), atk = Math.exp(-1 / (r * .004)), rel = Math.exp(-1 / (r * .09)); let g = .1, hold = 0;
  for (let i = 0; i < d.length; i++) { const k = Math.min(n - 1, Math.floor(i / F)), open = e[k] > th || (k + 2 < n && e[k + 2] > th);   /* открываемся на 20 мс раньше слова */
    if (open) hold = Math.round(r * .12); else if (hold > 0) hold--; const tgt = open || hold > 0 ? 1 : .1; g = tgt > g ? tgt + (g - tgt) * atk : tgt + (g - tgt) * rel; out[i] = d[i] * g; }
  return out;
}
let roomIR = null;
function room(o, r) { if (roomIR && roomIR.sampleRate === r) return roomIR; const n = Math.ceil(.55 * r), ir = o.createBuffer(2, n, r);
  for (let c = 0; c < 2; c++) { const x = ir.getChannelData(c); for (let i = 0; i < n; i++) x[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / n, 4) * (i < r * .004 ? 0 : 1); } return (roomIR = ir); }
async function fx(buf, kind, opt) {
  const r = buf.sampleRate, studio = opt.studio, amb = opt.amb, tail = (kind === 'hall' ? 2.2 : kind === 'echo' ? 1.2 : 0) + (amb > 0 ? .6 : 0), o = new OfflineAudioContext(1, buf.length + Math.ceil(tail * r), r);
  let data = prep(buf.getChannelData(0), r); if (kind === 'low' || kind === 'high') data = pitch(data, kind === 'low' ? .72 : 1.35);
  if (studio) { let pk = 0; for (let i = 0; i < data.length; i++) pk = Math.max(pk, Math.abs(data[i])); if (pk > 1e-4) { const g = .35 / pk; for (let i = 0; i < data.length; i++) data[i] *= g; } }   // ровный уровень до компрессора
  if (studio) data = gate(data, r);
  const b = o.createBuffer(1, data.length, r); b.copyToChannel(data, 0);
  const s = o.createBufferSource(); s.buffer = b; let last = s; const chain = (n) => { last.connect(n); last = n; return n; };
  if (studio) { const hp = o.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = 85; hp.Q.value = .7; chain(hp);
    const mud = o.createBiquadFilter(); mud.type = 'peaking'; mud.frequency.value = 320; mud.Q.value = 1; mud.gain.value = -2.5; chain(mud);
    const pr = o.createBiquadFilter(); pr.type = 'peaking'; pr.frequency.value = 3800; pr.Q.value = .9; pr.gain.value = 3; chain(pr);
    const ds = o.createBiquadFilter(); ds.type = 'highshelf'; ds.frequency.value = 9000; ds.gain.value = -2; chain(ds);
    const cp = o.createDynamicsCompressor(); cp.threshold.value = -22; cp.ratio.value = 3.5; cp.knee.value = 8; cp.attack.value = .006; cp.release.value = .12; chain(cp);
    }
  if (kind === 'radio') { const hp = o.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = 500; chain(hp); const lp = o.createBiquadFilter(); lp.type = 'lowpass'; lp.frequency.value = 3200; chain(lp);
    const ws = o.createWaveShaper(), cv = new Float32Array(1024); for (let i = 0; i < 1024; i++) { const x = i / 512 - 1; cv[i] = Math.tanh(x * 3); } ws.curve = cv; chain(ws); }
  if (kind === 'robot') { const g = o.createGain(); g.gain.value = 0; const osc = o.createOscillator(); osc.frequency.value = 55; osc.connect(g.gain); osc.start(); chain(g); }
  if (kind === 'low') { const lp = o.createBiquadFilter(); lp.type = 'lowshelf'; lp.frequency.value = 300; lp.gain.value = 6; chain(lp); }
  const dry = o.createGain(); last.connect(dry); dry.connect(o.destination);
  if (kind === 'echo') { const d = o.createDelay(1), fb = o.createGain(), wet = o.createGain(); d.delayTime.value = .28; fb.gain.value = .38; wet.gain.value = .5; last.connect(d); d.connect(fb); fb.connect(d); d.connect(wet); wet.connect(o.destination); }
  if (kind === 'hall') { const cv = o.createConvolver(), n = Math.ceil(2 * r), ir = o.createBuffer(2, n, r); for (let c = 0; c < 2; c++) { const x = ir.getChannelData(c); for (let i = 0; i < n; i++) x[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / n, 3); }
    cv.buffer = ir; const wet = o.createGain(); wet.gain.value = .45; last.connect(cv); cv.connect(wet); wet.connect(o.destination); }
  if (amb > 0) { const cv = o.createConvolver(); cv.buffer = room(o, r); const wet = o.createGain(); wet.gain.value = amb * .35; last.connect(cv); cv.connect(wet); wet.connect(o.destination); }   // голос «в сцене», а не наклеен сверху
  s.start(); const out = await o.startRendering();
  { const d = out.getChannelData(0); let pk = 0; for (let i = 0; i < d.length; i++) pk = Math.max(pk, Math.abs(d[i])); if (pk > 1e-4) { const g = .89 / pk; for (let i = 0; i < d.length; i++) d[i] *= g; } }   /* реплика — пик ровно −1 дБ: громко, но без перегруза */
  return out;
}

// лимитер с упреждением 5 мс и плавным отпусканием 120 мс: громкие места становятся тише заранее — без хрипа (раньше «срезали» пики tanh — отсюда искажения)
function limit(buf, ceil) {
  const n = buf.length, r = buf.sampleRate, L = buf.getChannelData(0), R = buf.getChannelData(1), la = Math.max(1, Math.round(r * .005)), rel = Math.exp(-1 / (r * .12)), att = Math.exp(-1 / la);
  const need = new Float32Array(n); for (let i = 0; i < n; i++) { const a = Math.max(Math.abs(L[i]), Math.abs(R[i])); need[i] = a > ceil ? ceil / a : 1; }
  const q = new Float32Array(n), dq = new Int32Array(n); let h = 0, t = 0;   // минимум need в окне [i, i+la] — очередь с монотонностью
  for (let j = 0; j < n + la; j++) {
    if (j < n) { while (t > h && need[dq[t - 1]] >= need[j]) t--; dq[t++] = j; }
    const i = j - la; if (i < 0) continue; while (dq[h] < i) h++; q[i] = need[dq[h]];
  }
  let g = 1;
  for (let i = 0; i < n; i++) { const tgt = q[i]; g = tgt < g ? tgt + (g - tgt) * att : tgt + (g - tgt) * rel; if (g > tgt && tgt < 1 && need[i] < 1) g = Math.min(g, need[i]); L[i] *= g; R[i] *= g; }   /* опускаемся плавно за 5 мс заранее, поднимаемся за 120 мс; на самом пике — не выше потолка */
}
function wav(buf) {
  const n = buf.length, ch = 2, b = new ArrayBuffer(44 + n * ch * 2), v = new DataView(b), w = (o, s) => { for (let i = 0; i < s.length; i++) v.setUint8(o + i, s.charCodeAt(i)); };
  w(0, 'RIFF'); v.setUint32(4, 36 + n * ch * 2, true); w(8, 'WAVEfmt '); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, ch, true); v.setUint32(24, buf.sampleRate, true);
  v.setUint32(28, buf.sampleRate * ch * 2, true); v.setUint16(32, ch * 2, true); v.setUint16(34, 16, true); w(36, 'data'); v.setUint32(40, n * ch * 2, true);
  const L = buf.getChannelData(0), R = buf.getChannelData(1); let o = 44; for (let i = 0; i < n; i++) { v.setInt16(o, Math.max(-1, Math.min(1, L[i])) * 32767, true); v.setInt16(o + 2, Math.max(-1, Math.min(1, R[i])) * 32767, true); o += 4; }
  return new Blob([b], { type: 'audio/wav' });
}

// растяжение/сжатие по времени без изменения высоты (WSOLA): кадры 40 мс, поиск лучшего совпадения ±10 мс
function stretch(src, r, ratio) {   // ratio > 1 — длиннее
  if (Math.abs(ratio - 1) < .01) return src.slice();
  const N = Math.round(r * .04), Ha = Math.round(N / 2 / ratio), Hs = Math.round(N / 2), tol = Math.round(r * .01), outLen = Math.round(src.length * ratio) + N;
  const out = new Float32Array(outLen), win = new Float32Array(N); for (let i = 0; i < N; i++) win[i] = .5 - .5 * Math.cos(2 * Math.PI * i / N);
  let pos = 0, prevEnd = 0, o = 0;
  while (pos + N + tol < src.length && o + N < outLen) {
    let best = 0, bv = -Infinity;
    if (o > 0) for (let d = -tol; d <= tol; d += 2) { const p = pos + d; if (p < 0) continue; let c = 0; for (let i = 0; i < N / 2; i += 4) c += src[p + i] * src[prevEnd + i]; if (c > bv) { bv = c; best = d; } }
    const p = Math.max(0, pos + best); for (let i = 0; i < N; i++) out[o + i] += src[p + i] * win[i];
    prevEnd = Math.min(src.length - N, p + Hs); pos += Ha; o += Hs;
  }
  return out.subarray(0, Math.round(src.length * ratio));
}
// где в записи начинается и кончается голос (−42 дБ, кадры 20 мс), с запасом 60 мс
function trim(d, r) {
  const F = Math.round(r * .02), th = Math.pow(10, -42 / 20); let a = -1, b = -1;
  for (let i = 0; i + F <= d.length; i += F) { let m = 0; for (let j = i; j < i + F; j++) m = Math.max(m, Math.abs(d[j])); if (m > th) { if (a < 0) a = i; b = i + F; } }
  if (a < 0) return [0, d.length]; const pad = Math.round(r * .06); return [Math.max(0, a - pad), Math.min(d.length, b + pad)];
}
// фразы по громкости дорожки голосов (если суфлёр выключен): кадры 30 мс, паузы ≥ 0,35 с делят фразы
function vad(buf) {
  const d = buf.getChannelData(0), r = buf.sampleRate, F = Math.round(r * .03), n = Math.floor(d.length / F), e = new Float32Array(n);
  for (let k = 0; k < n; k++) { let s = 0; for (let i = k * F; i < (k + 1) * F; i++) s += d[i] * d[i]; e[k] = Math.sqrt(s / F); }
  const sorted = Array.from(e).sort((a, b) => a - b), th = Math.max(.008, sorted[Math.floor(n * .9)] * .18), segs = []; let st = -1, last = -1;
  for (let k = 0; k < n; k++) { if (e[k] > th) { if (st < 0) st = k; last = k; } else if (st >= 0 && (k - last) * .03 > .35) { if ((last - st) * .03 > .3) segs.push({ s: st * .03, e: (last + 1) * .03, text: '' }); st = -1; } }
  if (st >= 0 && (last - st) * .03 > .3) segs.push({ s: st * .03, e: (last + 1) * .03, text: '' });
  return segs;
}
window.DubDSP = { pitch, prep, fx, limit, wav, stretch, trim, vad };
})();
