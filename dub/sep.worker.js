/* «Дубляж» — разделение звука на голоса и фон прямо в телефоне (Web Worker).
   Нейросеть MDX-Net «Kim Inst» (сообщество UVR) — сразу вытаскивает фон (музыку и звуки); голоса = смесь − фон. onnxruntime-web (WebGPU, если есть, иначе WASM).
   4 дек: замер на «сцене из фильма» (реплики 5 персонажей HTS + реверб + музыка + звуки, 60 с): фон чище на 2,1 дБ, чем у «Kim Vocal 2»
   (13,4 → 15,5 дБ SDR); куски по 6 с идут внахлёст на четверть с плавной сшивкой (без нахлёста — 12,9 дБ). TIGER-DnR (для фильмов) — 14,0 дБ и в 4 раза медленнее.
   Параметры как в UVR: n_fft 7680, hop 1024, dim_f 3072, dim_t 256, компенсация 1,013 (подобрана по замеру). */
const NFFT = 7680, HOP = 1024, DF = 3072, DT = 256, CH = HOP * (DT - 1), NB = NFFT / 2 + 1, COMP = 1.013, STEP = Math.round(CH * .75);
const ORT_VER = '1.20.1';
let ORT = null, sess = null;

// --- БПФ: радикс-2 на 16384 точек и Блюстейн для 7680 ---
const M = 16384, LOG = 14;
const rev = new Uint32Array(M); for (let i = 0; i < M; i++) { let r = 0, x = i; for (let b = 0; b < LOG; b++) { r = (r << 1) | (x & 1); x >>= 1; } rev[i] = r; }
const twR = new Float64Array(M / 2), twI = new Float64Array(M / 2); for (let i = 0; i < M / 2; i++) { twR[i] = Math.cos(-2 * Math.PI * i / M); twI[i] = Math.sin(-2 * Math.PI * i / M); }
function fft2(re, im) {   // на месте, прямое
  for (let i = 0; i < M; i++) { const j = rev[i]; if (j > i) { let t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; } }
  for (let s = 2, h = 1, st = M / 2; s <= M; s <<= 1, h <<= 1, st >>= 1)
    for (let i = 0; i < M; i += s) for (let k = 0, w = 0; k < h; k++, w += st) {
      const a = i + k, b = a + h, xr = re[b] * twR[w] - im[b] * twI[w], xi = re[b] * twI[w] + im[b] * twR[w];
      re[b] = re[a] - xr; im[b] = im[a] - xi; re[a] += xr; im[a] += xi; }
}
const N = NFFT, cR = new Float64Array(N), cI = new Float64Array(N), BR = new Float64Array(M), BI = new Float64Array(M);
for (let k = 0; k < N; k++) { const a = Math.PI * ((k * k) % (2 * N)) / N; cR[k] = Math.cos(a); cI[k] = -Math.sin(a); }   // w_k = e^{-iπk²/N}
BR[0] = cR[0]; BI[0] = -cI[0]; for (let k = 1; k < N; k++) { BR[k] = BR[M - k] = cR[k]; BI[k] = BI[M - k] = -cI[k]; } fft2(BR, BI);
const aR = new Float64Array(M), aI = new Float64Array(M);
function dft(xr, xi, or, oi) {   // прямое ДПФ длины 7680 (Блюстейн)
  aR.fill(0); aI.fill(0);
  for (let k = 0; k < N; k++) { aR[k] = xr[k] * cR[k] - xi[k] * cI[k]; aI[k] = xr[k] * cI[k] + xi[k] * cR[k]; }
  fft2(aR, aI);
  for (let k = 0; k < M; k++) { const r = aR[k] * BR[k] - aI[k] * BI[k], i = aR[k] * BI[k] + aI[k] * BR[k]; aR[k] = r; aI[k] = -i; }   // свёртка; сопряжение — для обратного через прямое
  fft2(aR, aI);
  for (let k = 0; k < N; k++) { const r = aR[k] / M, i = -aI[k] / M; or[k] = r * cR[k] - i * cI[k]; oi[k] = r * cI[k] + i * cR[k]; }
}
const win = new Float64Array(N); for (let i = 0; i < N; i++) win[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / N);
const zR = new Float64Array(N), zI = new Float64Array(N), ZR = new Float64Array(N), ZI = new Float64Array(N);

// STFT двух каналов сразу (L — действительная часть, R — мнимая); вход в модель [4, DF, DT]
function stftChunk(L, R, inp) {   // L, R — отрезок длины CH
  const pad = NFFT / 2, len = CH, at = (x, j) => { j -= pad; if (j < 0) j = -j; if (j >= len) j = 2 * len - 2 - j; return x[j]; };   // отражение по краям (center=True)
  for (let t = 0; t < DT; t++) {
    const o = t * HOP; for (let i = 0; i < N; i++) { zR[i] = at(L, o + i) * win[i]; zI[i] = at(R, o + i) * win[i]; }
    dft(zR, zI, ZR, ZI);
    for (let f = 0; f < DF; f++) { const g = (N - f) % N;
      const lr = (ZR[f] + ZR[g]) / 2, li = (ZI[f] - ZI[g]) / 2, rr = (ZI[f] + ZI[g]) / 2, ri = -(ZR[f] - ZR[g]) / 2;
      inp[(0 * DF + f) * DT + t] = lr; inp[(1 * DF + f) * DT + t] = li; inp[(2 * DF + f) * DT + t] = rr; inp[(3 * DF + f) * DT + t] = ri; }
  }
}
// обратное STFT: спектры L и R → сигнал длины CH (с нормировкой окна)
const olaL = new Float64Array(N + HOP * (DT - 1)), olaR = new Float64Array(N + HOP * (DT - 1)), wsum = new Float64Array(N + HOP * (DT - 1));
for (let t = 0; t < DT; t++) for (let i = 0; i < N; i++) wsum[t * HOP + i] += win[i] * win[i];
function istftChunk(out, vL, vR) {
  olaL.fill(0); olaR.fill(0);
  for (let t = 0; t < DT; t++) {
    zR.fill(0); zI.fill(0);
    for (let f = 0; f < DF; f++) {   // полный спектр: X = L + iR, эрмитово дополнение по каждому каналу
      const lr = out[(0 * DF + f) * DT + t], li = out[(1 * DF + f) * DT + t], rr = out[(2 * DF + f) * DT + t], ri = out[(3 * DF + f) * DT + t];
      zR[f] += lr - ri; zI[f] += li + rr;
      if (f > 0) { const g = N - f; zR[g] += lr + ri; zI[g] += -li + rr; }
    }
    // обратное ДПФ через прямое: x = conj(DFT(conj(X)))/N
    for (let i = 0; i < N; i++) zI[i] = -zI[i];
    dft(zR, zI, ZR, ZI);
    const o = t * HOP; for (let i = 0; i < N; i++) { olaL[o + i] += ZR[i] / N * win[i]; olaR[o + i] -= ZI[i] / N * win[i]; }
  }
  const pad = NFFT / 2; for (let i = 0; i < CH; i++) { const w = Math.max(wsum[i + pad], 1e-8); vL[i] = olaL[i + pad] / w; vR[i] = olaR[i + pad] / w; }
}

/* 4 дек: модель (66 МБ) качаем кусками по 4 МБ с повторами; каждый кусок сразу в кэш — после обрыва связи
   (даже после перезагрузки) докачка с того же места, а не с нуля. Сервер без кусков — обычная загрузка целиком. */
const PART = 4 << 20, sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function tryFetch(url, opt, ok) { let last; for (let k = 0; k < 8; k++) { try { const r = await fetch(url, opt); if (ok(r)) return r; last = new Error('HTTP ' + r.status); } catch (e) { last = e; } await sleep(Math.min(15000, 800 * 2 ** k)); } throw last; }
async function grab(urls, post) {
  let url = null, total = 0;
  for (const u of urls) { try { const h = await tryFetch(u, { headers: { Range: 'bytes=0-0' } }, (r) => r.status === 206 || r.status === 200); total = +((h.headers.get('content-range') || '').split('/')[1] || 0);
    try { await h.body.cancel(); } catch (e) {} if (h.status === 200 && !total) total = -1; url = u; break; } catch (e) {} }
  if (!url) throw new Error('network: model');
  if (total <= 0) { const r = await tryFetch(url, {}, (x) => x.ok), b = await r.arrayBuffer(); post({ t: 'dl', p: 1 }); return b; }
  const pc = await caches.open('dub-dl'), n = Math.ceil(total / PART), key = (i) => 'https://dub.local/part/sep-' + total + '/' + PART + '/' + i, out = new Uint8Array(total);
  for (let i = 0; i < n; i++) { const a = i * PART, b = Math.min(total, a + PART); let hit = await pc.match(key(i)), ab = hit ? await hit.arrayBuffer() : null;
    if (!ab || ab.byteLength !== b - a) { const r = await tryFetch(url, { headers: { Range: `bytes=${a}-${b - 1}` } }, (x) => x.status === 206); ab = await r.arrayBuffer();
      if (ab.byteLength !== b - a) { i--; await sleep(1000); continue; } try { await pc.put(key(i), new Response(ab.slice(0))); } catch (e) {} }
    out.set(new Uint8Array(ab), a); post({ t: 'dl', p: b / total }); }
  for (let i = 0; i < n; i++) pc.delete(key(i)).catch(() => {});
  return out.buffer;
}
async function load(modelUrl, post, base) {
  base = base || `https://cdn.jsdelivr.net/npm/onnxruntime-web@${ORT_VER}/dist/`;   // base — для проверки без сети
  if (!ORT) { importScripts(base + "ort.min.js"); ORT = self.ort; ORT.env.wasm.wasmPaths = base; ORT.env.wasm.numThreads = self.crossOriginIsolated ? Math.min(8, navigator.hardwareConcurrency || 4) : 1; }   // с изоляцией (sw.js) — на всех ядрах
  if (sess) return;
  let buf = null, cache = null;
  const ck = 'https://dub.local/Kim_Inst.onnx';   // ключ кэша — один, откуда бы ни скачали
  try { cache = await caches.open('dub-model-v2'); caches.delete('dub-model-v1').catch(() => {}); const hit = await cache.match(ck); if (hit) buf = await hit.arrayBuffer(); } catch (e) { cache = null; }
  if (!buf) {   // первая загрузка (66 МБ) — с полосой; потом лежит в кэше браузера
    buf = await grab([].concat(modelUrl), post);
    try { if (cache) await cache.put(ck, new Response(buf.slice(0))); } catch (e) {}
  }
  const eps = (self.navigator && navigator.gpu) ? ['webgpu', 'wasm'] : ['wasm'];
  for (const ep of eps) { try { sess = await ORT.InferenceSession.create(buf, { executionProviders: [ep] }); post({ t: 'ep', ep }); break; } catch (e) { if (ep === 'wasm') throw e; } }
}

self.onmessage = async (e) => {
  const d = e.data, post = (m, tr) => self.postMessage(m, tr || []);
  try {
    await load(d.model, post, d.ortBase);
    const L0 = d.L, R0 = d.R, len = L0.length, pad = CH, tot = pad + len + pad + CH;
    const L = new Float32Array(tot), R = new Float32Array(tot); L.set(L0, pad); R.set(R0, pad);
    const aL = new Float64Array(tot), aR = new Float64Array(tot), wt = new Float64Array(tot), inp = new Float32Array(4 * DF * DT), cL = new Float64Array(CH), cR2 = new Float64Array(CH);
    const fade = new Float64Array(CH); for (let i = 0; i < CH; i++) fade[i] = .5 - .5 * Math.cos(2 * Math.PI * (i + .5) / CH);   /* сшивка кусков внахлёст */
    const n = Math.ceil((len + pad) / STEP); let k = 0, t0 = Date.now();
    for (let i = 0; i < len + pad; i += STEP, k++) {
      stftChunk(L.subarray(i, i + CH), R.subarray(i, i + CH), inp);
      const res = await sess.run({ input: new ORT.Tensor('float32', inp, [1, 4, DF, DT]) }); const out = res.output.data;
      if (d.hq) {   // «максимальное качество» (как denoise в UVR): второй прогон на перевёрнутом сигнале, среднее — шум сети гасится, вдвое дольше
        const neg = new Float32Array(inp.length); for (let q = 0; q < inp.length; q++) neg[q] = -inp[q];
        const o2 = (await sess.run({ input: new ORT.Tensor('float32', neg, [1, 4, DF, DT]) })).output.data; for (let q = 0; q < out.length; q++) out[q] = (out[q] - o2[q]) / 2; }
      istftChunk(out, cL, cR2);
      for (let j = 0; j < CH; j++) { const p = i + j, f = fade[j]; aL[p] += cL[j] * f; aR[p] += cR2[j] * f; wt[p] += f; }
      const el = (Date.now() - t0) / 1000; post({ t: 'prog', p: (k + 1) / n, eta: el / (k + 1) * (n - k - 1) });
    }
    const bgL = new Float32Array(len), bgR = new Float32Array(len), vocL = new Float32Array(len), vocR = new Float32Array(len);
    for (let i = 0; i < len; i++) { const p = i + pad, w = Math.max(wt[p], 1e-6); bgL[i] = aL[p] / w * COMP; bgR[i] = aR[p] / w * COMP; vocL[i] = L0[i] - bgL[i]; vocR[i] = R0[i] - bgR[i]; }
    post({ t: 'done', bgL, bgR, vocL, vocR }, [bgL.buffer, bgR.buffer, vocL.buffer, vocR.buffer]);
  } catch (err) { post({ t: 'err', msg: String(err && err.message || err) }); }
};
