/* «Дубляж» — суфлёр: нейросеть Whisper (base, int8) распознаёт речь оригинала с временем фраз. Прямо в браузере (transformers.js), модуль-воркер.
   Вход: Float32Array 16 кГц моно (лучше — уже выделенные голоса). Выход: [{ s, e, text }]. Модель кэшируется браузером после первой загрузки (~77 МБ). */
import { pipeline, env } from 'https://cdn.jsdelivr.net/npm/@huggingface/transformers@3.0.2';
env.allowLocalModels = false;
/* 4 дек: при COOP/COEP onnxruntime сам запускает потоки-Worker'ы со скриптом с CDN — телефон не даёт (SecurityError: Failed to construct 'Worker'). Один поток — без лишних Worker'ов. */
env.backends.onnx.wasm.numThreads = 1; env.backends.onnx.wasm.proxy = false;
let asr = null;
self.onmessage = async (e) => {
  const post = (m) => self.postMessage(m);
  try {
    if (!asr) {
      const files = {};
      asr = await pipeline('automatic-speech-recognition', 'onnx-community/whisper-base', {
        dtype: { encoder_model: 'q8', decoder_model_merged: 'q8' }, device: 'wasm',
        progress_callback: (p) => { if (p.status === 'progress' && p.total) { files[p.file] = [p.loaded, p.total]; let a = 0, b = 0; for (const k in files) { a += files[k][0]; b += files[k][1]; } post({ t: 'dl', p: a / b }); } },
      });
    }
    post({ t: 'run' });
    const out = await asr(e.data.audio, { chunk_length_s: 30, stride_length_s: 5, return_timestamps: true, task: 'transcribe', language: e.data.lang || null });
    const segs = (out.chunks || []).map((c) => ({ s: c.timestamp[0] ?? 0, e: c.timestamp[1] ?? (c.timestamp[0] ?? 0) + 2, text: String(c.text || '').trim() })).filter((c) => c.text && c.e > c.s);
    post({ t: 'done', segs });
  } catch (err) { post({ t: 'err', msg: String(err && err.message || err) }); }
};
