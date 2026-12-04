/* «Дубляж» (Yompix, 3 дек 2026): любительская озвучка на телефоне.
   1) видео → 2) нейросеть убирает оригинальные голоса (sep.worker.js, всё на устройстве) → 3) запись своих реплик под картинку, эффекты голоса → 4) сохранить видео (ffmpeg.wasm, видео не перекодируется) или WAV. */
(() => {
'use strict';
const $ = (id) => document.getElementById(id);
const LANG = /^uk/i.test(navigator.language) ? 'uk' : /^(ru|be|kk)/i.test(navigator.language) ? 'ru' : 'en';
const D = {
  en: { title: 'DUBBING', sub: 'Your own voice-over on any video', s1: 'Pick a video', s1d: 'The AI removes the original voices and keeps the background, music and sound effects. Everything runs on your phone — the video is not uploaded anywhere.', pick: 'Pick a video',
    qFast: 'Fast', qMax: 'Max quality (×2 longer)', lgOrig: 'original speech', lgMe: 'your voice-over', pSound: 'Sound', vRoom: 'Ambience', tStudio: 'Studio voice', tStudioD: 'removes rumble, evens out loudness, adds clarity', tNs: 'Mic noise reduction', tNsD: 'turn off if you have a good mic and a quiet room', tPre: 'Count-in & 2 s pre-roll', tPreD: 'the video starts a bit earlier so you hit the moment', tLoud: 'YouTube / TikTok loudness', tLoudD: 'levels the result and stops distortion',
    s2: 'Remove voices', sep: 'Remove original voices', skip: 'Keep them — dub on top', s3: 'Voice-over', recHint: 'Put the cursor where the line goes and tap 🎙: the video rewinds 2 seconds, counts 3-2-1 — speak. Tap again to stop. Headphones work best.', mMix: 'Result', mBg: 'Background only', mOrig: 'Original',
    vBg: 'Background', vMe: 'My voice', vOrig: 'Orig. voices', vSync: 'Offset, ms', s4: 'My lines', noClips: 'Empty so far — record your first line.', s5: 'Save', saveV: 'Save video', saveA: 'Save audio only (WAV)',
    credit: 'Voice separation AI — MDX-Net “Kim Vocal 2” (Ultimate Vocal Remover community).' },
  uk: { title: 'ДУБЛЯЖ', sub: 'Своя озвучка поверх будь-якого відео', s1: 'Обери відео', s1d: 'Нейромережа прибере оригінальні голоси, а фон, музику й звуки залишить. Усе рахується прямо на телефоні — відео нікуди не відправляється.', pick: 'Обрати відео',
    qFast: 'Швидко', qMax: 'Макс. якість (×2 довше)', lgOrig: 'де говорили в оригіналі', lgMe: 'твоя озвучка', pSound: 'Звук', vRoom: 'Атмосфера', tStudio: 'Студійний голос', tStudioD: 'чистить гул, вирівнює гучність, додає розбірливість', tNs: 'Шумодав мікрофона', tNsD: 'вимкни, якщо в тебе гарний мікрофон і тиха кімната', tPre: 'Відлік і пре-рол 2 с', tPreD: 'відео починається трохи раніше, щоб влучити в момент', tLoud: 'Гучність як на YouTube / TikTok', tLoudD: 'вирівнює підсумок і не дає звуку хрипіти',
    s2: 'Прибрати голоси', sep: 'Прибрати оригінальні голоси', skip: 'Не прибирати — озвучити поверх', s3: 'Озвучка', recHint: 'Постав курсор на місце репліки й натисни 🎙: відео відмотається на 2 секунди, відлік 3-2-1 — і говори. Натисни ще раз — стоп. Краще в навушниках.', mMix: 'Підсумок', mBg: 'Тільки фон', mOrig: 'Оригінал',
    vBg: 'Фон', vMe: 'Мій голос', vOrig: 'Ориг. голоси', vSync: 'Зсув, мс', s4: 'Мої репліки', noClips: 'Поки порожньо — запиши першу репліку.', s5: 'Зберегти', saveV: 'Зберегти відео', saveA: 'Зберегти тільки звук (WAV)',
    credit: 'Нейромережа розділення голосу — MDX-Net «Kim Vocal 2» (спільнота Ultimate Vocal Remover).' },
};
const M = {   // сообщения
  ru: { dl: 'Скачиваю нейросеть (один раз, 67 МБ)…', run: 'Убираю голоса…', left: 'осталось ~', min: 'мин', sec: 'с', done: 'Готово! Голоса убраны.', err: 'Не получилось: ', hint: 'На телефоне это занимает примерно 1–4 минуты на минуту видео. Не закрывай страницу и не выключай экран.',
    cached: 'Это видео уже обработано — голоса убраны.', long: 'Видео длиннее 10 минут — телефону может не хватить памяти. Лучше обрезать.', mic: 'Нет доступа к микрофону. Разреши его в настройках браузера.', nudge: 'сдвинуть', fx: { none: 'Обычный', low: 'Низкий (монстр)', high: 'Высокий', radio: 'Рация', robot: 'Робот', echo: 'Эхо', hall: 'Зал' },
    mux: 'Собираю видео…', ffdl: 'Скачиваю модуль видео (один раз, 32 МБ)…', saved: 'Сохранено! Файл — в «Загрузках».', share: 'Поделиться', audioOnly: 'Это аудиофайл — сохраняю звук.', noAudio: 'Не удалось прочитать звук этого файла. Попробуй другое видео (MP4).', ep: { webgpu: 'видеокарта телефона', wasm: 'процессор' } },
  uk: { dl: 'Завантажую нейромережу (один раз, 67 МБ)…', run: 'Прибираю голоси…', left: 'залишилось ~', min: 'хв', sec: 'с', done: 'Готово! Голоси прибрано.', err: 'Не вийшло: ', hint: 'На телефоні це займає приблизно 1–4 хвилини на хвилину відео. Не закривай сторінку й не вимикай екран.',
    cached: 'Це відео вже оброблене — голоси прибрано.', long: 'Відео довше 10 хвилин — телефону може не вистачити пам’яті. Краще обрізати.', mic: 'Немає доступу до мікрофона. Дозволь його в налаштуваннях браузера.', nudge: 'зсунути', fx: { none: 'Звичайний', low: 'Низький (монстр)', high: 'Високий', radio: 'Рація', robot: 'Робот', echo: 'Луна', hall: 'Зала' },
    mux: 'Збираю відео…', ffdl: 'Завантажую модуль відео (один раз, 32 МБ)…', saved: 'Збережено! Файл — у «Завантаженнях».', share: 'Поділитися', audioOnly: 'Це аудіофайл — зберігаю звук.', noAudio: 'Не вдалося прочитати звук цього файлу. Спробуй інше відео (MP4).', ep: { webgpu: 'відеокарта телефона', wasm: 'процесор' } },
  en: { dl: 'Downloading the AI (once, 67 MB)…', run: 'Removing voices…', left: '~', min: 'min left', sec: 's left', done: 'Done! Voices removed.', err: 'Failed: ', hint: 'On a phone this takes roughly 1–4 minutes per minute of video. Keep the page open and the screen on.',
    cached: 'This video was already processed — voices removed.', long: 'The video is longer than 10 minutes — the phone may run out of memory. Better trim it.', mic: 'No microphone access. Allow it in the browser settings.', nudge: 'nudge', fx: { none: 'Normal', low: 'Low (monster)', high: 'High', radio: 'Radio', robot: 'Robot', echo: 'Echo', hall: 'Hall' },
    mux: 'Building the video…', ffdl: 'Downloading the video module (once, 32 MB)…', saved: 'Saved! The file is in Downloads.', share: 'Share', audioOnly: 'This is an audio file — saving the sound.', noAudio: 'Could not read this file’s audio. Try another video (MP4).', ep: { webgpu: 'phone GPU', wasm: 'CPU' } },
}[LANG === 'ru' ? 'ru' : LANG];
if (D[LANG]) document.querySelectorAll('[data-t]').forEach((e) => { const v = D[LANG][e.dataset.t]; if (v) e.textContent = v; });
document.documentElement.lang = LANG;

// изоляция страницы (многопоточная нейросеть): сервис-воркер ставит заголовки, страница один раз перезагружается
if ('serviceWorker' in navigator && location.protocol === 'https:') {
  navigator.serviceWorker.register('sw.js').then(() => { if (!window.crossOriginIsolated && !sessionStorage.getItem('dubCoi')) { sessionStorage.setItem('dubCoi', '1'); navigator.serviceWorker.ready.then(() => location.reload()); } }).catch(() => {});
}

const MODEL = ['model/Kim_Vocal_2.onnx', 'https://huggingface.co/seanghay/uvr_models/resolve/main/Kim_Vocal_2.onnx'];
const SR = 44100;
let ctx = null, file = null, isVideo = false, mixBuf = null, bgBuf = null, vocBuf = null, clips = [], recOn = false, mic = null, recNode = null, recChunks = [], recT0 = null;
let srcs = [], playT0 = 0, playing = false, mon = 'mix', idSeq = 1, wakeLock = null;
const vid = $('vid'), tl = $('tl'), tg = tl.getContext('2d');
const step = (n) => { for (let i = 1; i <= 4; i++) $('st' + i).classList.toggle('on', i <= n); };
let hq = 0; document.querySelectorAll('#qual [data-q]').forEach((b) => b.onclick = () => { hq = +b.dataset.q; document.querySelectorAll('#qual [data-q]').forEach((x) => x.classList.toggle('on', x === b)); });
const AC = () => { if (!ctx) { ctx = new (window.AudioContext || window.webkitAudioContext)({ latencyHint: 'interactive' }); gains(); } if (ctx.state === 'suspended') ctx.resume(); return ctx; };
let gBg, gOrig, gMe;
function gains() { gBg = ctx.createGain(); gOrig = ctx.createGain(); gMe = ctx.createGain(); const lim = ctx.createDynamicsCompressor(); lim.threshold.value = -3; lim.knee.value = 0; lim.ratio.value = 20; lim.attack.value = .003; lim.release.value = .15; lim.connect(ctx.destination); for (const g of [gBg, gOrig, gMe]) g.connect(lim); setGains(); }
const vol = (id) => +$(id).value / 100;
function setGains() {
  if (!ctx) return; for (const id of ['vBg', 'vMe', 'vOrig', 'vRoom']) $(id + 'V').textContent = $(id).value + '%'; $('vSyncV').textContent = $('vSync').value;
  const m = mon; gBg.gain.value = m === 'orig' ? 1 : vol('vBg'); gOrig.gain.value = m === 'orig' ? 1 : m === 'bg' ? 0 : vol('vOrig'); gMe.gain.value = m === 'mix' ? vol('vMe') : 0;
}
['vBg', 'vMe', 'vOrig', 'vSync', 'vRoom'].forEach((id) => $(id).addEventListener('input', () => { setGains(); drawTl(); }));
let roomT = 0; $('vRoom').addEventListener('change', () => { clearTimeout(roomT); roomT = setTimeout(reFx, 200); }); $('tStudio').addEventListener('change', reFx);
$('tNs').addEventListener('change', () => { if (mic) { try { mic.mediaStream.getTracks().forEach((t) => t.stop()); } catch (e) {} mic.disconnect(); mic = null; } });
document.querySelectorAll('#monSeg [data-mon]').forEach((b) => b.onclick = () => { mon = b.dataset.mon; document.querySelectorAll('#monSeg [data-mon]').forEach((x) => x.classList.toggle('on', x === b)); setGains(); });
const fmt = (t) => { t = Math.max(0, t); const m = Math.floor(t / 60), s = t - m * 60; return m + ':' + (s < 10 ? '0' : '') + s.toFixed(1); };
const keep = async (on) => { try { if (on && 'wakeLock' in navigator) wakeLock = await navigator.wakeLock.request('screen'); else if (!on && wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) {} };

/* ---------- 1. файл ---------- */
$('bPick').onclick = () => $('file').click();
$('file').onchange = async () => {
  const f = $('file').files[0]; if (!f) return; file = f; isVideo = /^video\//.test(f.type) || /\.(mp4|mov|webm|mkv|m4v|3gp)$/i.test(f.name);
  $('fInfo').textContent = f.name + ' · ' + (f.size / 1048576).toFixed(1) + ' MB'; AC();
  try { mixBuf = await ctx.decodeAudioData(await f.arrayBuffer()); } catch (e) { $('fInfo').textContent = M.noAudio; return; }
  if (mixBuf.numberOfChannels === 1) { const b = ctx.createBuffer(2, mixBuf.length, mixBuf.sampleRate); b.copyToChannel(mixBuf.getChannelData(0), 0); b.copyToChannel(mixBuf.getChannelData(0), 1); mixBuf = b; }
  vid.src = URL.createObjectURL(f); vid.classList.toggle('hide', !isVideo);
  clips = []; bgBuf = vocBuf = null; step(2); $('sSep').classList.remove('hide'); $('sepHint').textContent = M.hint + (mixBuf.duration > 600 ? ' ' + M.long : '');
  $('sepBar').style.width = '0'; $('sepTxt').textContent = ''; $('bSep').disabled = false;
  const c = await dbGet(key()); if (c) { bgBuf = toBuf(c.bg); vocBuf = toBuf(c.voc); $('sepBar').style.width = '100%'; $('sepTxt').textContent = M.cached; studio(); }
};
const key = () => file.name + '|' + file.size + '|' + file.lastModified;

/* ---------- 2. разделение ---------- */
async function resample(buf, rate) {   // буфер → другая частота (через OfflineAudioContext)
  if (buf.sampleRate === rate) return buf;
  const o = new OfflineAudioContext(2, Math.ceil(buf.duration * rate), rate), s = o.createBufferSource(); s.buffer = buf; s.connect(o.destination); s.start(); return o.startRendering();
}
$('bSkip').onclick = () => { bgBuf = mixBuf; vocBuf = null; studio(); };
$('bSep').onclick = async () => {
  $('bSep').disabled = true; keep(true);
  const b44 = await resample(mixBuf, SR), w = new Worker('sep.worker.js?v=1');
  const L = b44.getChannelData(0).slice(), R = b44.getChannelData(1).slice();
  const res = await new Promise((ok) => { w.onmessage = (e) => { const d = e.data;
    if (d.t === 'dl') { $('sepBar').style.width = (d.p * 100).toFixed(0) + '%'; $('sepTxt').textContent = M.dl + ' ' + (d.p * 100).toFixed(0) + '%'; }
    else if (d.t === 'ep') { w.ep = d.ep; }
    else if (d.t === 'prog') { $('sepBar').style.width = (d.p * 100).toFixed(0) + '%'; const s = Math.round(d.eta); $('sepTxt').textContent = M.run + ' ' + (d.p * 100).toFixed(0) + '% · ' + M.left + (s >= 90 ? Math.round(s / 60) + ' ' + M.min : s + ' ' + M.sec) + (w.ep ? ' · ' + M.ep[w.ep] : ''); }
    else if (d.t === 'done' || d.t === 'err') ok(d); };
    w.postMessage({ model: MODEL, L, R, hq, ortBase: new URLSearchParams(location.search).get('ortbase') || undefined }, [L.buffer, R.buffer]); });
  w.terminate(); keep(false);
  if (res.t === 'err') { $('sepTxt').textContent = M.err + res.msg; $('bSep').disabled = false; return; }
  const mk = (a, b) => { const x = new AudioBuffer({ numberOfChannels: 2, length: a.length, sampleRate: SR }); x.copyToChannel(a, 0); x.copyToChannel(b, 1); return x; };
  bgBuf = await resample(mk(res.bgL, res.bgR), ctx.sampleRate); vocBuf = await resample(mk(res.vocL, res.vocR), ctx.sampleRate);
  dbPut(key(), { bg: fromBuf(bgBuf), voc: fromBuf(vocBuf) });
  $('sepTxt').textContent = M.done; studio();
};

/* ---------- 3. студия: воспроизведение ---------- */
function studio() { step(3); for (const id of ['sStudio', 'sClips', 'sOut']) $(id).classList.remove('hide'); fitTl(); setGains(); peaks = null; drawTl(); renderClips(); $('sStudio').scrollIntoView({ behavior: 'smooth' }); }
const dur = () => (bgBuf || mixBuf).duration;
const now = () => playing ? ctx.currentTime - playT0 : (isVideo ? vid.currentTime : pausedT);
let pausedT = 0;
function stopSrc() { for (const s of srcs) try { s.stop(); } catch (e) {} srcs = []; }
function startAudio(t) {
  stopSrc(); const at = ctx.currentTime + .06; playT0 = at - t; const sync = +$('vSync').value / 1000;
  const add = (buf, g, start, off) => { if (!buf) return; const s = ctx.createBufferSource(); s.buffer = buf; s.connect(g); s.start(Math.max(at, at + start - t), Math.max(0, off)); srcs.push(s); };
  add(bgBuf, gBg, t, t); add(vocBuf, gOrig, t, t);
  for (const c of clips) { const b = c.fxBuf || c.buf, st = c.start + sync; if (st + b.duration > t) add(b, gMe, Math.max(t, st), t - st); }
}
async function play(from) {
  AC(); const t = from != null ? from : now(); if (isVideo) { vid.currentTime = t; const pr = vid.play(); if (pr) pr.catch(() => {}); }   /* не ждём play(): после перемотки обещание может висеть, пока грузится кадр */
  startAudio(isVideo ? vid.currentTime : t); playing = true; $('bPlay').textContent = '⏸';
}
function pause() { if (!playing) return; pausedT = now(); playing = false; stopSrc(); if (isVideo) vid.pause(); $('bPlay').textContent = '▶'; if (recOn) recStop(); }
$('bPlay').onclick = () => { if (playing) pause(); else play(); };
$('bBack').onclick = () => seek(now() - 5); $('bFwd').onclick = () => seek(now() + 5);
function seek(t) { t = Math.max(0, Math.min(dur() - .05, t)); if (recOn) return; const was = playing; if (was) { stopSrc(); playing = false; } pausedT = t; if (isVideo) vid.currentTime = t; if (was) play(t); drawTl(); }
(function tick() {
  if (playing) { const t = now();
    if (isVideo && Math.abs(vid.currentTime - t) > .15 && !vid.seeking) startAudio(vid.currentTime);   // видео отстало/убежало — звук догоняет картинку
    if (t >= dur() - .02) { pause(); pausedT = 0; } }
  $('tm').textContent = fmt(now()) + ' / ' + fmt(mixBuf ? dur() : 0); drawTl(); requestAnimationFrame(tick);
})();

/* ---------- дорожка ---------- */
let peaks = null;
let vpeaks = null;
function fitTl() { const r = tl.getBoundingClientRect(), d = Math.min(2, devicePixelRatio || 1); tl.width = Math.max(300, r.width * d); tl.height = 86 * d; peaks = vpeaks = null; }
addEventListener('resize', () => { if (bgBuf || mixBuf) { fitTl(); drawTl(); } });
function drawTl() {
  if (!(bgBuf || mixBuf) || $('sStudio').classList.contains('hide')) return; const W = tl.width, H = tl.height, T = dur(), h2 = H / 2;
  const pk = (buf) => { const p = new Float32Array(W); if (!buf) return p; const d = buf.getChannelData(0), n = d.length / W; for (let x = 0; x < W; x++) { let m = 0; for (let i = Math.floor(x * n), e = Math.floor((x + 1) * n); i < e; i += 8) m = Math.max(m, Math.abs(d[i])); p[x] = m; } return p; };
  if (!peaks) peaks = pk(bgBuf || mixBuf); if (!vpeaks) vpeaks = pk(vocBuf);
  tg.fillStyle = '#0c0f14'; tg.fillRect(0, 0, W, H); tg.fillStyle = 'rgba(255,255,255,.05)'; tg.fillRect(0, h2, W, 1);
  tg.fillStyle = '#2b3440'; for (let x = 0; x < W; x++) { const h = Math.min(1, peaks[x] * 1.4) * h2 * .8; tg.fillRect(x, (h2 - h) / 2, 1, h); }   // верх: фон
  if (vocBuf) { tg.fillStyle = 'rgba(79,179,255,.85)'; for (let x = 0; x < W; x++) { const h = Math.min(1, vpeaks[x] * 2.2) * h2 * .85; if (h > 1) tg.fillRect(x, (h2 - h) / 2, 1, h); } }   // поверх — где говорили в оригинале
  const sync = +$('vSync').value / 1000;
  for (const c of clips) { const x0 = (c.start + sync) / T * W, x1 = (c.start + sync + c.buf.duration) / T * W; tg.fillStyle = c.id === selId ? 'rgba(255,107,125,.95)' : 'rgba(255,48,72,.7)'; tg.fillRect(x0, h2 + H * .08, Math.max(2, x1 - x0), h2 - H * .16); }   // низ: моя озвучка
  if (recOn && recT0 != null && now() > recT0) { const x0 = recT0 / T * W, x1 = now() / T * W; tg.fillStyle = '#ff3048'; tg.fillRect(x0, h2 + H * .05, Math.max(2, x1 - x0), h2 - H * .1); }
  const px = now() / T * W; tg.fillStyle = '#fff'; tg.fillRect(px - 1, 0, 2, H);
}
tl.addEventListener('pointerdown', (e) => { const r = tl.getBoundingClientRect(); seek((e.clientX - r.left) / r.width * dur()); });

/* ---------- запись ---------- */
const WORKLET = `class R extends AudioWorkletProcessor { process(i) { const c = i[0]; if (c && c[0]) this.port.postMessage({ t: currentTime, d: c[0].slice() }); return true; } } registerProcessor('rec', R);`;
async function micOn() {
  if (mic) return true;
  try { const ns = $('tNs').checked, st = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: ns, autoGainControl: false, channelCount: 1, sampleRate: ctx.sampleRate } });   /* 5 дек (владелец: «хрипит, а в диктофоне нет»): без автоусиления браузера — оно на Android «качает» и перегружает */
    if (!recNode) await ctx.audioWorklet.addModule(URL.createObjectURL(new Blob([WORKLET], { type: 'text/javascript' })));
    mic = ctx.createMediaStreamSource(st);   /* mic.mediaStream — уже есть у узла (только чтение) */
    if (!recNode) { recNode = new AudioWorkletNode(ctx, 'rec'); const mute = ctx.createGain(); mute.gain.value = 0; recNode.connect(mute); mute.connect(ctx.destination);
      recNode.port.onmessage = (e) => { if (recOn && e.data.t - playT0 >= recT0 - .02) recChunks.push(e.data); }; }   // до точки записи (пре-ролл) — не пишем
    mic.connect(recNode); return true;
  } catch (e) { alert(M.mic); return false; }
}
$('rec').onclick = async () => {
  AC(); if (recOn || counting) { counting = false; $('count').classList.add('hide'); return recStop(); } if (!(await micOn())) return;
  const at = now(), pre = $('tPre').checked ? Math.min(2, at) : 0; if (playing) pause();
  recChunks = []; recT0 = at; $('rec').classList.add('on');
  if (pre > 0) { counting = true; await play(at - pre); recOn = true; const c = $('count'); c.classList.remove('hide');   // отсчёт идёт, пока играет пре-ролл; пишем с точки at
    const tickC = () => { if (!counting) return; const left = at - now(); if (left <= 0) { counting = false; c.classList.add('hide'); $('recdot').classList.remove('hide'); return; } c.textContent = Math.ceil(left * 1.5); requestAnimationFrame(tickC); }; tickC(); }
  else { recOn = true; $('recdot').classList.remove('hide'); if (!playing) await play(at); }
};
let counting = false;
function recStop() {
  recOn = false; $('rec').classList.remove('on'); $('recdot').classList.add('hide'); const ch = recChunks; recChunks = []; const t0 = recT0; recT0 = null; if (playing) pause();
  if (!ch.length) return; const n = ch.reduce((a, c) => a + c.d.length, 0); if (n < ctx.sampleRate * .25) return;   // меньше четверти секунды — случайное нажатие
  const buf = ctx.createBuffer(1, n, ctx.sampleRate), d = buf.getChannelData(0); let o = 0; for (const c of ch) { d.set(c.d, o); o += c.d.length; }
  // где в видео начинается реплика: время первого кадра микрофона на шкале воспроизведения, минус задержка вывода звука (её слышал человек позже)
  const lat = (ctx.outputLatency || 0) + (ctx.baseLatency || 0), start = Math.max(0, ch[0].t - playT0 - lat);
  clips = clips.filter((c) => c.start + c.buf.duration <= start || c.start >= start + buf.duration);   // перезапись поверх старой реплики
  const c = { id: idSeq++, start, buf, fx: 'none', fxBuf: null }; clips.push(c); clips.sort((a, b) => a.start - b.start); selId = c.id; step(4); renderClips(); drawTl(); void t0;
  fx(c.buf, c.fx).then((b) => { c.fxBuf = b; });
}

/* ---------- реплики и эффекты ---------- */
let selId = 0;
function renderClips() {
  $('noClips').classList.toggle('hide', clips.length > 0);
  $('clips').innerHTML = clips.map((c, i) => `<div class="clip" data-id="${c.id}"><div class="top"><span><em>#${i + 1}</em>${fmt(c.start)} – ${fmt(c.start + c.buf.duration)}</span>
    <button data-a="l" title="−50 мс">◀</button><button data-a="r" title="+50 мс">▶</button><button data-a="play">▷</button><button data-a="del">🗑</button></div>
    <div class="chips">${Object.keys(M.fx).map((k) => `<button data-fx="${k}" class="${k === c.fx ? 'on' : ''}">${M.fx[k]}</button>`).join('')}</div></div>`).join('');
  $('clips').querySelectorAll('.clip').forEach((el) => { const c = clips.find((x) => x.id === +el.dataset.id);
    el.onclick = () => { selId = c.id; drawTl(); };
    el.querySelector('[data-a=play]').onclick = () => { pause(); play(Math.max(0, c.start - .6)); setTimeout(() => { if (playing && now() > c.start + c.buf.duration + .3) pause(); }, (c.buf.duration + 1.1) * 1000); };
    el.querySelector('[data-a=del]').onclick = () => { clips = clips.filter((x) => x !== c); renderClips(); drawTl(); };
    const nud = (d) => { c.start = Math.max(0, c.start + d); renderClips(); drawTl(); };   // подвинуть реплику на 50 мс
    el.querySelector('[data-a=l]').onclick = () => nud(-.05); el.querySelector('[data-a=r]').onclick = () => nud(.05);
    el.querySelectorAll('[data-fx]').forEach((b) => b.onclick = async () => { c.fx = b.dataset.fx; renderClips(); c.fxBuf = await fx(c.buf, c.fx); }); });
}
function reFx() { for (const c of clips) fx(c.buf, c.fx).then((b) => { c.fxBuf = b; }); }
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
let roomIR = null;
function room(o, r) { if (roomIR && roomIR.sampleRate === r) return roomIR; const n = Math.ceil(.55 * r), ir = o.createBuffer(2, n, r);
  for (let c = 0; c < 2; c++) { const x = ir.getChannelData(c); for (let i = 0; i < n; i++) x[i] = (Math.random() * 2 - 1) * Math.pow(1 - i / n, 4) * (i < r * .004 ? 0 : 1); } return (roomIR = ir); }
async function fx(buf, kind) {
  const r = buf.sampleRate, studio = $('tStudio').checked, amb = +$('vRoom').value / 100, tail = (kind === 'hall' ? 2.2 : kind === 'echo' ? 1.2 : 0) + (amb > 0 ? .6 : 0), o = new OfflineAudioContext(1, buf.length + Math.ceil(tail * r), r);
  let data = prep(buf.getChannelData(0), r); if (kind === 'low' || kind === 'high') data = pitch(data, kind === 'low' ? .72 : 1.35);
  if (studio) { let pk = 0; for (let i = 0; i < data.length; i++) pk = Math.max(pk, Math.abs(data[i])); if (pk > 1e-4) { const g = .35 / pk; for (let i = 0; i < data.length; i++) data[i] *= g; } }   // ровный уровень до компрессора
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

/* ---------- 4. сохранить ---------- */
async function renderMix() {
  const r = ctx.sampleRate, T = dur(), o = new OfflineAudioContext(2, Math.ceil(T * r), r), sync = +$('vSync').value / 1000;
  const put = (buf, g, at) => { if (!buf) return; const s = o.createBufferSource(), gn = o.createGain(); gn.gain.value = g; s.buffer = buf; s.connect(gn); gn.connect(o.destination); if (at >= 0) s.start(at); else s.start(0, -at); };
  put(bgBuf, vol('vBg'), 0); put(vocBuf, vol('vOrig'), 0); for (const c of clips) put(c.fxBuf || c.buf, vol('vMe'), c.start + sync);
  const out = await o.startRendering(); let pk = 0;
  if ($('tLoud').checked) { let sum = 0, n = 0; for (let c = 0; c < 2; c++) { const d = out.getChannelData(c); for (let i = 0; i < d.length; i += 4) { sum += d[i] * d[i]; n++; } }
    const rms = Math.sqrt(sum / Math.max(1, n)), g = Math.min(2.5, Math.pow(10, -18 / 20) / Math.max(1e-6, rms));   /* громкость ≈ как на YouTube; не больше ×2,5 */
    for (let c = 0; c < 2; c++) { const d = out.getChannelData(c); for (let i = 0; i < d.length; i++) d[i] *= g; }
    limit(out, .89); }
  for (let c = 0; c < 2; c++) { const d = out.getChannelData(c); for (let i = 0; i < d.length; i++) pk = Math.max(pk, Math.abs(d[i])); }
  if (pk > .98) for (let c = 0; c < 2; c++) { const d = out.getChannelData(c); for (let i = 0; i < d.length; i++) d[i] *= .98 / pk; }   // не клиппуем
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
function save(blob, name) {
  const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = name; document.body.appendChild(a); a.click(); a.remove();
  $('outTxt').innerHTML = M.saved; const f = new File([blob], name, { type: blob.type });
  if (navigator.canShare && navigator.canShare({ files: [f] })) { const b = document.createElement('button'); b.className = 'btn ghost'; b.textContent = M.share; b.onclick = () => navigator.share({ files: [f] }).catch(() => {}); $('outTxt').appendChild(b); }
}
const base = () => file.name.replace(/\.[^.]+$/, '') + '_dub';
$('bWav').onclick = async () => { pause(); save(wav(await renderMix()), base() + '.wav'); };
let ff = null;
async function ffLoad() {
  if (ff) return ff; $('outTxt').textContent = M.ffdl; $('outBarW').classList.remove('hide');
  await new Promise((ok, no) => { const s = document.createElement('script'); s.src = 'lib/ffmpeg.js'; s.onload = ok; s.onerror = no; document.head.appendChild(s); });
  const C = 'https://cdn.jsdelivr.net/npm/@ffmpeg/core@0.12.6/dist/esm/';   // ESM: воркер ffmpeg.wasm — модульный, UMD-ядро в нём не грузится
  const blobURL = async (u, type, prog) => { const r = await fetch(u), tot = +r.headers.get('content-length') || 0, rd = r.body.getReader(), parts = []; let got = 0;
    for (;;) { const { done, value } = await rd.read(); if (done) break; parts.push(value); got += value.length; if (prog && tot) $('outBar').style.width = (got / tot * 100).toFixed(0) + '%'; }
    return URL.createObjectURL(new Blob(parts, { type })); };
  const f = new FFmpegWASM.FFmpeg();
  await f.load({ coreURL: await blobURL(C + 'ffmpeg-core.js', 'text/javascript'), wasmURL: await blobURL(C + 'ffmpeg-core.wasm', 'application/wasm', true), classWorkerURL: new URL('lib/814.ffmpeg.js', location.href).href });
  return (ff = f);
}
$('bVid').onclick = async () => {
  pause(); if (!isVideo) { $('outTxt').textContent = M.audioOnly; return save(wav(await renderMix()), base() + '.wav'); }
  $('bVid').disabled = true; keep(true);
  try {
    const a = wav(await renderMix()), f = await ffLoad(), ext = (file.name.match(/\.([a-z0-9]+)$/i) || [, 'mp4'])[1].toLowerCase();
    $('outTxt').textContent = M.mux; $('outBar').style.width = '0';
    f.on('progress', ({ progress }) => { $('outBar').style.width = Math.min(100, progress * 100).toFixed(0) + '%'; });
    await f.writeFile('in.' + ext, new Uint8Array(await file.arrayBuffer())); await f.writeFile('a.wav', new Uint8Array(await a.arrayBuffer()));
    let out = 'out.mp4', rc = await f.exec(['-i', 'in.' + ext, '-i', 'a.wav', '-map', '0:v:0', '-map', '1:a:0', '-c:v', 'copy', '-c:a', 'aac', '-b:a', '192k', '-shortest', '-movflags', '+faststart', out]);
    if (rc !== 0) { out = 'out.mkv'; rc = await f.exec(['-i', 'in.' + ext, '-i', 'a.wav', '-map', '0:v:0', '-map', '1:a:0', '-c:v', 'copy', '-c:a', 'aac', '-b:a', '192k', '-shortest', out]); }   // видео не влезло в MP4 без перекодирования
    if (rc !== 0) throw new Error('ffmpeg ' + rc);
    const data = await f.readFile(out); save(new Blob([data.buffer], { type: out.endsWith('mp4') ? 'video/mp4' : 'video/x-matroska' }), base() + out.slice(3));
    for (const n of ['in.' + ext, 'a.wav', out]) try { await f.deleteFile(n); } catch (e) {}
  } catch (e) { $('outTxt').textContent = M.err + (e.message || e); }
  $('bVid').disabled = false; keep(false);
};

/* ---------- сохранённые разделения (IndexedDB): то же видео второй раз — без ожидания ---------- */
const db = () => new Promise((ok, no) => { const r = indexedDB.open('dub', 1); r.onupgradeneeded = () => r.result.createObjectStore('sep'); r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error); });
async function dbGet(k) { try { const d = await db(); return await new Promise((ok) => { const q = d.transaction('sep').objectStore('sep').get(k); q.onsuccess = () => ok(q.result || null); q.onerror = () => ok(null); }); } catch (e) { return null; } }
async function dbPut(k, v) { try { const d = await db(); const tx = d.transaction('sep', 'readwrite'), st = tx.objectStore('sep'); const all = st.getAllKeys(); all.onsuccess = () => { for (const x of all.result.slice(0, Math.max(0, all.result.length - 2))) st.delete(x); st.put(v, k); }; } catch (e) {} }   // храним 3 последних видео
const fromBuf = (b) => ({ r: b.sampleRate, l: b.getChannelData(0), rr: b.getChannelData(1) });
const toBuf = (o) => { const b = new AudioBuffer({ numberOfChannels: 2, length: o.l.length, sampleRate: o.r }); b.copyToChannel(o.l, 0); b.copyToChannel(o.rr, 1); return b; };

window.__dub = { get clips() { return clips; }, get rec() { return { on: recOn, n: recChunks.length, mic: !!mic, st: ctx && ctx.state, playing }; }, get bg() { return bgBuf; }, renderMix, wav };   // для проверки
})();
