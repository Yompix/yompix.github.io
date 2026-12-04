/* «Дубляж» — суфлёр: нейросеть Whisper (small, int8; 4 дек — base путала русский/украинский: ошибка в каждом 2-м слове, small — в 9-м) распознаёт речь оригинала с временем фраз. Прямо в браузере (transformers.js), модуль-воркер.
   Вход: Float32Array 16 кГц моно (лучше — уже выделенные голоса). Выход: [{ s, e, text }]. Модель кэшируется браузером после первой загрузки (small ~250 МБ). */
import { pipeline, env, Tensor } from 'https://cdn.jsdelivr.net/npm/@huggingface/transformers@3.0.2';
env.allowLocalModels = false;
/* 4 дек: при COOP/COEP onnxruntime сам запускает потоки-Worker'ы со скриптом с CDN — телефон не даёт (SecurityError: Failed to construct 'Worker'). Один поток — без лишних Worker'ов. */
env.backends.onnx.wasm.numThreads = 1; env.backends.onnx.wasm.proxy = false;
let asr = null;
/* 4 дек: на телефоне большой файл нейросети (157 МБ) обрывался посередине — «network error», и всё заново. Теперь качаем сами кусками по 4 МБ
   с повторами; каждый кусок сразу в кэш, так что после обрыва (даже после перезагрузки страницы) докачка идёт с того же места.
   Готовый файл кладём в кэш transformers.js под тем же адресом — дальше он берёт его оттуда. */
const HF = 'https://huggingface.co/', PART = 4 << 20;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function tryFetch(url, opt, ok) { let last; for (let k = 0; k < 8; k++) { try { const r = await fetch(url, opt); if (ok(r)) return r; last = new Error('HTTP ' + r.status); } catch (e) { last = e; } await sleep(Math.min(15000, 800 * 2 ** k)); } throw last; }
const pkey = (url, i) => 'https://dub.local/part/' + PART + '/' + i + '/' + encodeURIComponent(url);   /* не «#»: кэш браузера отбрасывает #, и все куски были под одним ключом */
async function grab(url, onProg) {
  const tc = await caches.open('transformers-cache'); if (await tc.match(url)) return;
  const h = await tryFetch(url, { headers: { Range: 'bytes=0-0' } }, (r) => r.status === 206 || r.status === 200);
  const total = +((h.headers.get('content-range') || '').split('/')[1] || 0); try { await h.body.cancel(); } catch (e) {} if (!total) return;   /* сервер не сказал размер — пусть качает сама библиотека */
  const pc = await caches.open('dub-dl'), n = Math.ceil(total / PART), parts = []; let got = 0;
  for (let i = 0; i < n; i++) { const key = pkey(url, i), a = i * PART, b = Math.min(total, a + PART) - 1; let hit = await pc.match(key);
    if (!hit) { const r = await tryFetch(url, { headers: { Range: `bytes=${a}-${b}` } }, (x) => x.status === 206); const buf = await r.arrayBuffer();
      if (buf.byteLength !== b - a + 1) { i--; await sleep(1000); continue; } await pc.put(key, new Response(buf)); hit = await pc.match(key); }
    parts.push(await hit.blob()); got += b - a + 1; onProg(got, total); }
  const all = new Blob(parts); if (all.size !== total) { for (let i = 0; i < n; i++) await pc.delete(pkey(url, i)); throw new Error('network: download size'); }
  await tc.put(url, new Response(all, { headers: { 'content-type': 'application/octet-stream', 'content-length': String(total) } }));
  for (let i = 0; i < n; i++) pc.delete(pkey(url, i)).catch(() => {});
}
/* 4 дек: без языка transformers.js 3.0.2 не определяет его, а ПЕРЕВОДИТ на английский (отсюда «бессмыслица»). Определяем сами:
   берём самые «голосовые» 30 с, один шаг декодера после <|startoftranscript|> и самый вероятный токен языка. */
async function detect(audio) {
  const W = 16000 * 30; let best = -1, bs = 0;
  for (let st = 0; st < Math.max(1, audio.length - W + 1); st += 16000 * 5) { let en = 0; for (let i = st; i < Math.min(audio.length, st + W); i += 4) en += audio[i] * audio[i]; if (en > best) { best = en; bs = st; } }
  const { input_features } = await asr.processor(audio.subarray(bs, bs + W));
  const ids = asr.tokenizer.model.tokens_to_ids, sot = ids.get('<|startoftranscript|>');
  const out = await asr.model({ input_features, decoder_input_ids: new Tensor('int64', BigInt64Array.from([BigInt(sot)]), [1, 1]) });
  const L = out.logits.data, off = L.length - out.logits.dims[2]; let top = null, tv = -Infinity;
  for (const [tok, id] of ids) { const m = /^<\|([a-z]{2,3}|haw)\|>$/.exec(tok); if (m && id > sot && id < sot + 110 && L[off + id] > tv) { tv = L[off + id]; top = m[1]; } }
  return top;
}
self.onmessage = async (e) => {
  const post = (m) => self.postMessage(m);
  try {
    if (!asr) {
      const model = e.data.model || 'onnx-community/whisper-small', big = ['onnx/encoder_model_quantized.onnx', 'onnx/decoder_model_merged_quantized.onnx'], prog = {};
      for (const f of big) await grab(HF + model + '/resolve/main/' + f, (g, t) => { prog[f] = [g, t]; let a = 0, b = 0; for (const k in prog) { a += prog[k][0]; b += prog[k][1]; } post({ t: 'dl', p: a / Math.max(b, 249e6) }); });
      post({ t: 'dl', p: 1 });
      for (let k = 0; ; k++) { try { asr = await pipeline('automatic-speech-recognition', model, { dtype: { encoder_model: 'q8', decoder_model_merged: 'q8' }, device: 'wasm' }); break; }
        catch (er) { if (k >= 3 || !/network|fetch|load/i.test(String(er && er.message || er))) throw er; await sleep(2000 * (k + 1)); } }   /* мелкие файлы — тоже с повторами */
    }
    post({ t: 'run' });
    let lang = e.data.lang || null; if (!lang) { try { lang = await detect(e.data.audio); } catch (er) { lang = null; } }
    const out = await asr(e.data.audio, { chunk_length_s: 30, stride_length_s: 5, return_timestamps: true, task: 'transcribe', language: lang });
    const segs = (out.chunks || []).map((c) => ({ s: c.timestamp[0] ?? 0, e: c.timestamp[1] ?? (c.timestamp[0] ?? 0) + 2, text: String(c.text || '').trim() })).filter((c) => c.text && c.e > c.s);
    post({ t: 'done', segs, lang });
  } catch (err) { post({ t: 'err', msg: String(err && err.message || err) }); }
};
