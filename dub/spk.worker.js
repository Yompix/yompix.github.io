/* «Дубляж» — кто говорит: нейросеть WeSpeaker (ResNet34, VoxCeleb; 26 МБ, кэшируется) даёт «отпечаток голоса» каждой фразы,
   похожие отпечатки собираются в персонажей (агломеративная кластеризация по косинусной близости).
   Вход: { audio: Float32Array 16 кГц моно (лучше — выделенные голоса), ph: [{ s, e }] }. Выход: { t: 'done', spk: [номер персонажа для каждой фразы] }. */
import { AutoProcessor, AutoModel, env } from 'https://cdn.jsdelivr.net/npm/@huggingface/transformers@3.0.2';
env.allowLocalModels = false;
env.backends.onnx.wasm.numThreads = 1; env.backends.onnx.wasm.proxy = false;   /* как в asr.worker.js: без Worker'ов с CDN */
const ID = 'onnx-community/wespeaker-voxceleb-resnet34-LM';
let proc = null, model = null;
const norm = (v) => { let s = 0; for (const x of v) s += x * x; s = Math.sqrt(s) || 1; return v.map((x) => x / s); };
const cos = (a, b) => { let s = 0; for (let i = 0; i < a.length; i++) s += a[i] * b[i]; return s; };
// персонажи: средняя связь (UPGMA) по косинусной близости, в два прохода. 1) строго (.25) — разные голоса не смешиваются;
// 2) обрывки (персонаж меньше 3 с речи — короткие фразы, у Whisper их границы грубые) присоединяются к самому похожему, если близость ≥ .15.
// Проверено на репликах 5 персонажей Hush Till Six (с музыкой и после «убрать голоса»). Персонаж 1 — у кого больше всего фраз
function cluster(emb, len, th = .25, th2 = .15, small = 3) {
  const n = emb.length; if (!n) return []; const S = emb.map((a) => emb.map((b) => cos(a, b))), sz = new Array(n).fill(1), du = len.slice(), alive = new Array(n).fill(true), mem = emb.map((_, i) => [i]);
  const merge = (i, j) => { for (let k = 0; k < n; k++) if (alive[k] && k !== i && k !== j) S[i][k] = S[k][i] = (S[i][k] * sz[i] + S[j][k] * sz[j]) / (sz[i] + sz[j]);
    sz[i] += sz[j]; du[i] += du[j]; alive[j] = false; mem[i] = mem[i].concat(mem[j]); };
  for (;;) { let bv = -2, bi = -1, bj = -1;
    for (let i = 0; i < n; i++) if (alive[i]) for (let j = i + 1; j < n; j++) if (alive[j] && S[i][j] > bv) { bv = S[i][j]; bi = i; bj = j; }
    if (bi < 0 || bv < th) break; merge(bi, bj); }
  for (;;) { let bv = -2, bi = -1, bj = -1;
    for (let i = 0; i < n; i++) if (alive[i] && du[i] < small) for (let j = 0; j < n; j++) if (alive[j] && j !== i && S[i][j] > bv) { bv = S[i][j]; bi = i; bj = j; }
    if (bi < 0 || bv < th2) break; merge(bj, bi); }
  const groups = mem.filter((_, i) => alive[i]).sort((a, b) => b.length - a.length), out = new Array(n);
  groups.forEach((g, k) => g.forEach((i) => { out[i] = k; })); return out;
}
self.onmessage = async (e) => {
  const post = (m) => self.postMessage(m);
  try {
    const { audio, ph } = e.data, R = 16000, TH = e.data.th || .25;
    if (!model) { const files = {}; const pc = (p) => { if (p.status === 'progress' && p.total) { files[p.file] = [p.loaded, p.total]; let a = 0, b = 0; for (const k in files) { a += files[k][0]; b += files[k][1]; } post({ t: 'dl', p: a / b }); } };
      proc = await AutoProcessor.from_pretrained(ID, { progress_callback: pc }); model = await AutoModel.from_pretrained(ID, { dtype: 'fp32', device: 'wasm', progress_callback: pc }); }
    const emb = [], len = [];
    for (let i = 0; i < ph.length; i++) {
      const s = Math.max(0, Math.floor(ph[i].s * R)), en = Math.min(audio.length, Math.ceil(ph[i].e * R)); let seg = audio.subarray(s, en);
      if (seg.length < R * .4) { const c = Math.floor((s + en) / 2); seg = audio.subarray(Math.max(0, c - R * .2), Math.min(audio.length, c + R * .2)); }   /* слишком короткую берём 0,4 с вокруг середины */
      const inp = await proc(seg), out = await model(inp), t = out.embeddings || out.last_hidden_state || Object.values(out)[0];
      emb.push(norm(Array.from(t.data))); len.push(seg.length / R); post({ t: 'prog', p: (i + 1) / ph.length });
    }
    const spk = cluster(emb, len, TH);
    post({ t: 'done', spk, n: Math.max(-1, ...spk) + 1, ...(e.data.dbg ? { emb, len } : {}) });
  } catch (err) { post({ t: 'err', msg: String(err && err.message || err) }); }
};
