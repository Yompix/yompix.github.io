/* «Дубляж» — суфлёр: нейросеть Whisper (small, int8; 4 дек — base путала русский/украинский: ошибка в каждом 2-м слове, small — в 9-м) распознаёт речь оригинала с временем фраз. Прямо в браузере (transformers.js), модуль-воркер.
   Вход: Float32Array 16 кГц моно (лучше — уже выделенные голоса). Выход: [{ s, e, text }]. Модель кэшируется браузером после первой загрузки (small ~250 МБ). */
import { pipeline, env, Tensor } from 'https://cdn.jsdelivr.net/npm/@huggingface/transformers@3.0.2';
env.allowLocalModels = false;
/* 4 дек: при COOP/COEP onnxruntime сам запускает потоки-Worker'ы со скриптом с CDN — телефон не даёт (SecurityError: Failed to construct 'Worker'). Один поток — без лишних Worker'ов. */
env.backends.onnx.wasm.numThreads = 1; env.backends.onnx.wasm.proxy = false;
let asr = null;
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
      const files = {};
      asr = await pipeline('automatic-speech-recognition', e.data.model || 'onnx-community/whisper-small', {
        dtype: { encoder_model: 'q8', decoder_model_merged: 'q8' }, device: 'wasm',
        progress_callback: (p) => { if (p.status === 'progress' && p.total) { files[p.file] = [p.loaded, p.total]; let a = 0, b = 0; for (const k in files) { a += files[k][0]; b += files[k][1]; } post({ t: 'dl', p: a / b }); } },
      });
    }
    post({ t: 'run' });
    let lang = e.data.lang || null; if (!lang) { try { lang = await detect(e.data.audio); } catch (er) { lang = null; } }
    const out = await asr(e.data.audio, { chunk_length_s: 30, stride_length_s: 5, return_timestamps: true, task: 'transcribe', language: lang });
    const segs = (out.chunks || []).map((c) => ({ s: c.timestamp[0] ?? 0, e: c.timestamp[1] ?? (c.timestamp[0] ?? 0) + 2, text: String(c.text || '').trim() })).filter((c) => c.text && c.e > c.s);
    post({ t: 'done', segs, lang });
  } catch (err) { post({ t: 'err', msg: String(err && err.message || err) }); }
};
