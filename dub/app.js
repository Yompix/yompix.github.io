/* «Дубляж» 2.0 (Yompix, 6 дек 2026): студия озвучки на телефоне — по фразам, как в настоящем дубляже.
   Экраны: 1) выбрать видео → 2) подготовка (нейросети: убрать голоса — sep.worker.js, текст фраз — asr.worker.js) → 3) студия: фраза за фразой
   (суфлёр с текстом поверх видео, пре-ролл с отсчётом, автостоп в конце фразы, подгонка дубля под длину фразы) → 4) сохранить MP4/WAV.
   Звук: audio.js (DubDSP). Всё считается на устройстве. */
(() => {
'use strict';
const $ = (id) => document.getElementById(id), DSP = window.DubDSP;
const LANG = /^uk/i.test(navigator.language) ? 'uk' : /^(ru|be|kk)/i.test(navigator.language) ? 'ru' : 'en';
const D = {
  en: { title: 'Dubbing', sub: 'A voice-over studio on your phone', h1: 'Dub any video with your own voice', h1d: 'The AI removes the original voices, keeps the music and sound, and shows the text of every line. All on your phone.', pick: 'Pick a video',
    oSep: 'Remove original voices', oSepD: 'music and sound effects stay', oAsr: 'Prompter — line text', oAsrD: 'the AI transcribes what is said', oLang: 'Original language', go: 'Start',
    pDl: 'Downloading the AI (once)', pSep: 'Removing voices', pAsr: 'Finding the lines', pHint: 'Keep the page open and the screen on. Usually 1–4 minutes per minute of video.',
    saveV: 'Save video', saveA: 'Audio only (WAV)', done: 'Done', setT: 'Sound settings', mMix: 'Result', mBg: 'Background', mOrig: 'Original', vBg: 'Background', vMe: 'My voice', vOrig: 'Orig. voices', vRoom: 'Ambience', vSync: 'Offset, ms',
    tFit: 'Fit to the line length', tFitD: 'your take lands exactly where the original was', tStudio: 'Studio voice', tStudioD: 'removes rumble, evens out loudness', tNs: 'Mic noise reduction', tNsD: 'if it is noisy around you', tLoud: 'YouTube loudness', tLoudD: 'for the saved video', tHq: 'Max cleaning quality', tHqD: 'for new videos, twice as long', close: 'Close',
    credit: 'AI: MDX-Net “Kim Vocal 2” (Ultimate Vocal Remover), Whisper (OpenAI).' },
  uk: { title: 'Дубляж', sub: 'Студія озвучки в телефоні', h1: 'Озвуч будь-яке відео своїм голосом', h1d: 'Нейромережа прибере оригінальні голоси, залишить музику й звуки та покаже текст кожної фрази. Усе — прямо на телефоні.', pick: 'Обрати відео',
    oSep: 'Прибрати оригінальні голоси', oSepD: 'музика й звуки залишаться', oAsr: 'Суфлер — текст фраз', oAsrD: 'нейромережа розпізнає, що кажуть', oLang: 'Мова оригіналу', go: 'Почати',
    pDl: 'Завантаження нейромереж (один раз)', pSep: 'Прибираю голоси', pAsr: 'Розпізнаю фрази', pHint: 'Не закривай сторінку й не вимикай екран. Зазвичай 1–4 хвилини на хвилину відео.',
    saveV: 'Зберегти відео', saveA: 'Тільки звук (WAV)', done: 'Готово', setT: 'Налаштування звуку', mMix: 'Підсумок', mBg: 'Тільки фон', mOrig: 'Оригінал', vBg: 'Фон', vMe: 'Мій голос', vOrig: 'Ориг. голоси', vRoom: 'Атмосфера', vSync: 'Зсув, мс',
    tFit: 'Підганяти під довжину фрази', tFitD: 'твоя репліка точно лягає на місце оригіналу', tStudio: 'Студійний голос', tStudioD: 'чистить гул, вирівнює гучність', tNs: 'Шумодав мікрофона', tNsD: 'якщо навколо шумно', tLoud: 'Гучність як на YouTube', tLoudD: 'для збереженого відео', tHq: 'Макс. якість очищення', tHqD: 'для нових відео, удвічі довше', close: 'Закрити',
    credit: 'Нейромережі: MDX-Net «Kim Vocal 2» (Ultimate Vocal Remover), Whisper (OpenAI).' },
};
const M = {
  ru: { prep: 'Подготовка', studio: 'Озвучка', save: 'Сохранить', phrases: 'фраз', of: 'из', noText: 'фраза без текста', cached: 'уже готово', err: 'Не получилось: ', long: 'Видео длиннее 10 минут — телефону может не хватить памяти.',
    mic: 'Нет доступа к микрофону. Разреши его в настройках браузера.', fx: { none: 'Обычный', low: 'Монстр', high: 'Высокий', radio: 'Рация', robot: 'Робот', echo: 'Эхо', hall: 'Зал' }, noAudio: 'Не удалось прочитать звук этого файла. Попробуй другое видео (MP4).',
    mux: 'Собираю видео…', ffdl: 'Загружаю модуль видео (один раз, 32 МБ)…', saved: 'Сохранено! Файл — в «Загрузках».', share: 'Поделиться', voiced: 'Озвучено', hint: 'Выбери фразу и нажми 🎙 — отсчёт 3-2-1, и говори. Запись сама остановится в конце фразы.' },
  uk: { prep: 'Підготовка', studio: 'Озвучка', save: 'Зберегти', phrases: 'фраз', of: 'з', noText: 'фраза без тексту', cached: 'вже готово', err: 'Не вийшло: ', long: 'Відео довше 10 хвилин — телефону може не вистачити пам’яті.',
    mic: 'Немає доступу до мікрофона. Дозволь його в налаштуваннях браузера.', fx: { none: 'Звичайний', low: 'Монстр', high: 'Високий', radio: 'Рація', robot: 'Робот', echo: 'Луна', hall: 'Зала' }, noAudio: 'Не вдалося прочитати звук цього файлу. Спробуй інше відео (MP4).',
    mux: 'Збираю відео…', ffdl: 'Завантажую модуль відео (один раз, 32 МБ)…', saved: 'Збережено! Файл — у «Завантаженнях».', share: 'Поділитися', voiced: 'Озвучено', hint: 'Обери фразу й натисни 🎙 — відлік 3-2-1, і говори. Запис сам зупиниться в кінці фрази.' },
  en: { prep: 'Preparing', studio: 'Voice-over', save: 'Save', phrases: 'lines', of: 'of', noText: 'line without text', cached: 'ready', err: 'Failed: ', long: 'The video is longer than 10 minutes — the phone may run out of memory.',
    mic: 'No microphone access. Allow it in the browser settings.', fx: { none: 'Normal', low: 'Monster', high: 'High', radio: 'Radio', robot: 'Robot', echo: 'Echo', hall: 'Hall' }, noAudio: 'Could not read this file’s audio. Try another video (MP4).',
    mux: 'Building the video…', ffdl: 'Downloading the video module (once, 32 MB)…', saved: 'Saved! The file is in Downloads.', share: 'Share', voiced: 'Voiced', hint: 'Pick a line and tap 🎙 — a 3-2-1 count-in, then speak. Recording stops by itself at the end of the line.' },
}[LANG];
if (D[LANG]) document.querySelectorAll('[data-t]').forEach((e) => { const v = D[LANG][e.dataset.t]; if (v) e.textContent = v; });
document.documentElement.lang = LANG;
if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js').then(() => { if (!window.crossOriginIsolated && !sessionStorage.getItem('dubCoi')) { sessionStorage.setItem('dubCoi', '1'); navigator.serviceWorker.ready.then(() => location.reload()); } }).catch(() => {});

const MODEL = ['model/Kim_Vocal_2.onnx', 'https://huggingface.co/seanghay/uvr_models/resolve/main/Kim_Vocal_2.onnx'], SR = 44100;
const LS = { get(k, d) { try { const v = localStorage.getItem('dub_' + k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } }, set(k, v) { try { localStorage.setItem('dub_' + k, JSON.stringify(v)); } catch (e) {} } };
let ctx = null, file = null, isVideo = false, mixBuf = null, bgBuf = null, vocBuf = null, phrases = [], sel = -1, wakeLock = null;
let srcs = [], playT0 = 0, playing = false, pausedT = 0, mon = 'mix', stopAt = null;
let recOn = false, counting = false, recT0 = null, recChunks = [], mic = null, recNode = null, recPh = -1;
const vid = $('vid'), tl = $('tl'), tg = tl.getContext('2d');
const fmt = (t) => { t = Math.max(0, t); const m = Math.floor(t / 60), s = t - m * 60; return m + ':' + (s < 10 ? '0' : '') + s.toFixed(1); };
const keep = async (on) => { try { if (on && 'wakeLock' in navigator) wakeLock = await navigator.wakeLock.request('screen'); else if (!on && wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) {} };
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

/* ---------- экраны ---------- */
const SCR = ['scrPick', 'scrPrep', 'scrStudio', 'scrSave'];
function show(id) {
  if (playing) pause(); SCR.forEach((s) => $(s).classList.toggle('on', s === id)); const i = SCR.indexOf(id);
  $('bBackScr').classList.toggle('hide', i === 0); $('bSet').classList.toggle('hide', i < 2); $('dock').classList.toggle('hide', id !== 'scrStudio');
  $('ttlSub').textContent = i === 0 ? ((D[LANG] || {}).sub || 'Студия озвучки в телефоне') : [M.prep, M.studio, M.save][i - 1] + (file ? ' · ' + file.name : '');
  if (id === 'scrStudio') { fitTl(); renderPh(); } scrollTo(0, 0);
}
$('bBackScr').onclick = () => { const i = SCR.findIndex((s) => $(s).classList.contains('on')); show(SCR[i === 3 ? 2 : i === 2 ? 1 : 0]); };
$('bSet').onclick = () => $('sheet').classList.add('on'); $('bSetX').onclick = () => $('sheet').classList.remove('on');
$('sheet').onclick = (e) => { if (e.target === $('sheet')) $('sheet').classList.remove('on'); };
for (const id of ['vBg', 'vMe', 'vOrig', 'vRoom', 'vSync']) { const v = LS.get(id, null); if (v != null) $(id).value = v; }   // настройки помнятся
for (const id of ['tFit', 'tStudio', 'tNs', 'tLoud', 'tHq', 'oSep', 'oAsr']) { const v = LS.get(id, null); if (v != null) $(id).checked = v; }
$('oLang').value = LS.get('lang', 'english');

/* ---------- звук: контекст, громкости ---------- */
let gBg, gOrig, gMe;
const AC = () => { if (!ctx) { ctx = new (window.AudioContext || window.webkitAudioContext)({ latencyHint: 'interactive' });
  gBg = ctx.createGain(); gOrig = ctx.createGain(); gMe = ctx.createGain(); const lim = ctx.createDynamicsCompressor(); lim.threshold.value = -3; lim.knee.value = 0; lim.ratio.value = 20; lim.attack.value = .003; lim.release.value = .15; lim.connect(ctx.destination);
  for (const g of [gBg, gOrig, gMe]) g.connect(lim); setGains(); } if (ctx.state === 'suspended') ctx.resume(); return ctx; };
const vol = (id) => +$(id).value / 100;
function setGains() { for (const id of ['vBg', 'vMe', 'vOrig', 'vRoom']) $(id + 'V').textContent = $(id).value + '%'; $('vSyncV').textContent = $('vSync').value; if (!ctx) return;
  gBg.gain.value = mon === 'orig' ? 1 : vol('vBg'); gOrig.gain.value = mon === 'orig' ? 1 : mon === 'bg' ? 0 : vol('vOrig'); gMe.gain.value = mon === 'mix' ? vol('vMe') : 0; }
setGains();
for (const id of ['vBg', 'vMe', 'vOrig', 'vRoom', 'vSync']) $(id).addEventListener('input', () => { LS.set(id, +$(id).value); setGains(); drawTl(); });
for (const id of ['tFit', 'tStudio', 'tNs', 'tLoud', 'tHq', 'oSep', 'oAsr']) $(id).addEventListener('change', () => LS.set(id, $(id).checked));
$('oLang').onchange = () => LS.set('lang', $('oLang').value);
const langVis = () => $('langRow').classList.toggle('hide', !$('oAsr').checked); $('oAsr').addEventListener('change', langVis); langVis();
let reT = 0; const reFxAll = () => { clearTimeout(reT); reT = setTimeout(() => phrases.forEach((p) => p.take && render(p)), 250); };
$('vRoom').addEventListener('change', reFxAll); $('tStudio').addEventListener('change', reFxAll); $('tFit').addEventListener('change', reFxAll);
$('tNs').addEventListener('change', () => { if (mic) { try { mic.mediaStream.getTracks().forEach((t) => t.stop()); } catch (e) {} mic.disconnect(); mic = null; } });
document.querySelectorAll('#monSeg [data-mon]').forEach((b) => b.onclick = () => { mon = b.dataset.mon; document.querySelectorAll('#monSeg [data-mon]').forEach((x) => x.classList.toggle('on', x === b)); setGains(); });

/* ---------- 1. файл ---------- */
$('bPick').onclick = () => $('file').click();
$('file').onchange = async () => {
  const f = $('file').files[0]; if (!f) return; file = f; isVideo = /^video\//.test(f.type) || /\.(mp4|mov|webm|mkv|m4v|3gp)$/i.test(f.name); AC(); $('fErr').textContent = '';
  try { mixBuf = await ctx.decodeAudioData(await f.arrayBuffer()); } catch (e) { $('fErr').textContent = M.noAudio; return; }
  if (mixBuf.numberOfChannels === 1) { const b = ctx.createBuffer(2, mixBuf.length, mixBuf.sampleRate); b.copyToChannel(mixBuf.getChannelData(0), 0); b.copyToChannel(mixBuf.getChannelData(0), 1); mixBuf = b; }
  vid.src = URL.createObjectURL(f); vid.parentNode.classList.toggle('hide', !isVideo); bgBuf = vocBuf = null; phrases = []; sel = -1;
  $('prog').classList.add('hide'); $('bGo').disabled = false; if (mixBuf.duration > 600) $('fErr').textContent = M.long;
  show('scrPrep');
};
const key = () => file.name + '|' + file.size + '|' + file.lastModified;

/* ---------- 2. подготовка: голоса и фразы ---------- */
async function resample(buf, rate, ch = 2) { if (buf.sampleRate === rate && buf.numberOfChannels === ch) return buf;
  const o = new OfflineAudioContext(ch, Math.ceil(buf.duration * rate), rate), s = o.createBufferSource(); s.buffer = buf; s.connect(o.destination); s.start(); return o.startRendering(); }
const row = (id, st, txt) => { const r = $(id); r.classList.remove('run', 'ok', 'hide'); if (st) r.classList.add(st); r.querySelector('i').textContent = st === 'ok' ? '✓' : ''; if (txt != null) r.querySelector('em').textContent = txt; };
$('bGo').onclick = async () => {
  $('bGo').disabled = true; $('prog').classList.remove('hide'); keep(true);
  const doSep = $('oSep').checked, doAsr = $('oAsr').checked, k = key() + '|' + (doAsr ? $('oLang').value : '');
  $('pDl').classList.add('hide'); $('pSep').classList.toggle('hide', !doSep); $('pAsr').classList.toggle('hide', !doAsr); $('pBar').style.width = '0';
  const c = await dbGet(k);
  try {
    if (doSep) { if (c && c.bg) { bgBuf = toBuf(c.bg); vocBuf = toBuf(c.voc); row('pSep', 'ok', M.cached); } else { row('pSep', 'run'); await separate(); row('pSep', 'ok', ''); } }
    else { bgBuf = mixBuf; vocBuf = null; }
    if (doAsr) { if (c && c.ph) { phrases = c.ph.map((p) => ({ s: p.s, e: p.e, text: p.text, take: null })); row('pAsr', 'ok', M.cached); } else { row('pAsr', 'run'); phrases = (await recognize()).map((p) => ({ ...p, take: null })); row('pAsr', 'ok', phrases.length + ' ' + M.phrases); } }
    else phrases = DSP.vad(vocBuf || mixBuf).map((p) => ({ ...p, take: null }));
    if (doSep || doAsr) dbPut(k, { bg: doSep ? fromBuf(bgBuf) : null, voc: vocBuf ? fromBuf(vocBuf) : null, ph: doAsr ? phrases.map(({ s, e, text }) => ({ s, e, text })) : null });
    keep(false); sel = phrases.length ? 0 : -1; pausedT = sel >= 0 ? Math.max(0, phrases[0].s - .3) : 0; if (isVideo) vid.currentTime = pausedT; show('scrStudio');
  } catch (e) { keep(false); $('bGo').disabled = false; row(doSep && !bgBuf ? 'pSep' : 'pAsr', '', M.err + (e.message || e)); }
};
async function separate() {
  const b44 = await resample(mixBuf, SR), w = new Worker('sep.worker.js?v=2'), L = b44.getChannelData(0).slice(), R = b44.getChannelData(1).slice();
  const res = await new Promise((ok) => { w.onmessage = (e) => { const d = e.data;
    if (d.t === 'dl') { row('pDl', 'run', Math.round(d.p * 100) + '%'); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'prog') { if (!$('pDl').classList.contains('hide')) row('pDl', 'ok', ''); const s = Math.round(d.eta); row('pSep', 'run', Math.round(d.p * 100) + '% · ~' + (s >= 90 ? Math.round(s / 60) + ' min' : s + ' s')); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'done' || d.t === 'err') ok(d); };
    w.postMessage({ model: MODEL, L, R, hq: $('tHq').checked ? 1 : 0, ortBase: new URLSearchParams(location.search).get('ortbase') || undefined }, [L.buffer, R.buffer]); });
  w.terminate(); if (res.t === 'err') throw new Error(res.msg);
  const mk = (a, b) => { const x = new AudioBuffer({ numberOfChannels: 2, length: a.length, sampleRate: SR }); x.copyToChannel(a, 0); x.copyToChannel(b, 1); return x; };
  bgBuf = await resample(mk(res.bgL, res.bgR), ctx.sampleRate); vocBuf = await resample(mk(res.vocL, res.vocR), ctx.sampleRate);
}
async function recognize() {   // Whisper по чистым голосам (если убраны) — точнее
  const a16 = await resample(vocBuf || mixBuf, 16000, 1), w = new Worker('asr.worker.js?v=1', { type: 'module' });
  const res = await new Promise((ok) => { w.onmessage = (e) => { const d = e.data;
    if (d.t === 'dl') { row('pDl', 'run', Math.round(d.p * 100) + '%'); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'run') { if (!$('pDl').classList.contains('hide')) row('pDl', 'ok', ''); row('pAsr', 'run', '…'); $('pBar').style.width = '100%'; }
    else if (d.t === 'done' || d.t === 'err') ok(d); };
    w.postMessage({ audio: a16.getChannelData(0), lang: $('oLang').value }); });
  w.terminate(); if (res.t === 'err') throw new Error(res.msg);
  // длинные куски (> 7 с) делим по паузам в голосе: дубль удобнее писать короткими фразами
  const out = [], v = vocBuf ? DSP.vad(vocBuf) : [];
  for (const s of res.segs) { const sub = v.filter((x) => x.e > s.s && x.s < s.e); if (s.e - s.s <= 7 || sub.length < 2) { out.push(s); continue; }
    const words = s.text.split(/\s+/), tot = s.e - s.s; let wi = 0;
    sub.forEach((x, i) => { const a = Math.max(s.s, x.s), b = i === sub.length - 1 ? s.e : Math.min(s.e, x.e), n = i === sub.length - 1 ? words.length - wi : Math.max(1, Math.round(words.length * (b - a) / tot));
      out.push({ s: a, e: b, text: words.slice(wi, wi + n).join(' ') }); wi += n; }); }
  return out.filter((p) => p.text);
}

/* ---------- 3. студия: воспроизведение ---------- */
const dur = () => (bgBuf || mixBuf).duration;
const now = () => playing ? ctx.currentTime - playT0 : pausedT;
function stopSrc() { for (const s of srcs) try { s.stop(); } catch (e) {} srcs = []; }
function startAudio(t) {
  stopSrc(); const at = ctx.currentTime + .06; playT0 = at - t; const sync = +$('vSync').value / 1000;
  const add = (buf, g, start, off) => { if (!buf) return; const s = ctx.createBufferSource(); s.buffer = buf; s.connect(g); s.start(Math.max(at, at + start - t), Math.max(0, off)); srcs.push(s); };
  add(bgBuf || mixBuf, gBg, t, t); add(vocBuf, gOrig, t, t);
  for (const p of phrases) if (p.take && p.take.out) { const st = p.take.at + sync; if (st + p.take.out.duration > t) add(p.take.out, gMe, Math.max(t, st), t - st); }
}
function play(from, until) {
  AC(); const t = Math.max(0, from != null ? from : now()); stopAt = until ?? null;
  if (isVideo) { vid.currentTime = t; const pr = vid.play(); if (pr) pr.catch(() => {}); }
  startAudio(t); playing = true; $('bPlay').textContent = '⏸';
}
function pause() { if (!playing) return; pausedT = now(); playing = false; stopSrc(); if (isVideo) vid.pause(); $('bPlay').textContent = '▶'; stopAt = null; if (recOn || counting) recStop(); }
$('bPlay').onclick = () => { if (playing) pause(); else play(); };
function selPh(i, seekTo = true) { sel = i; if (seekTo && phrases[i]) { if (playing) pause(); pausedT = Math.max(0, phrases[i].s - .3); if (isVideo) vid.currentTime = pausedT; } renderPh(); drawTl(); const el = document.querySelector(`.ph[data-i="${i}"]`); if (el && el.scrollIntoView) el.scrollIntoView({ block: 'nearest', behavior: 'smooth' }); }
$('bPrev').onclick = () => { if (phrases.length) selPh(Math.max(0, sel - 1)); else { pausedT = Math.max(0, now() - 5); if (isVideo) vid.currentTime = pausedT; } };
$('bNext').onclick = () => { if (phrases.length) selPh(Math.min(phrases.length - 1, sel + 1)); else { pausedT = Math.min(dur(), now() + 5); if (isVideo) vid.currentTime = pausedT; } };
$('bDone').onclick = () => { show('scrSave'); prepSave(); };
(function tick() {
  if (playing) { const t = now();
    if (isVideo && Math.abs(vid.currentTime - t) > .15 && !vid.seeking) startAudio(vid.currentTime);
    if (recOn && stopAt != null && t >= stopAt) recStop(); else if (!recOn && !counting && stopAt != null && t >= stopAt) pause();
    if (playing && t >= dur() - .02) { pause(); pausedT = 0; } }
  if (mixBuf && $('scrStudio').classList.contains('on')) { $('tNow').textContent = fmt(now()); $('tAll').textContent = fmt(dur()); promptUpd(); drawTl(); }
  requestAnimationFrame(tick);
})();
// суфлёр: текущая фраза поверх видео, пройденная часть — белым (как караоке), ниже — следующая
function promptUpd() {
  const t = now(), has = phrases.some((p) => p.text); $('prompt').classList.toggle('hide', !has); if (!has) return;
  let i = phrases.findIndex((p) => t >= p.s - .25 && t <= p.e + .2); if (i < 0) i = (recOn || counting) && recPh >= 0 ? recPh : sel;
  const p = phrases[i]; if (!p) { $('pText').textContent = ''; $('pNext').textContent = ''; return; }
  const k = Math.max(0, Math.min(1, (t - p.s) / Math.max(.1, p.e - p.s))), n = Math.round(p.text.length * k), html = `<span>${esc(p.text.slice(0, n))}</span>${esc(p.text.slice(n))}`;
  if ($('pText').innerHTML !== html) $('pText').innerHTML = html; const nx = phrases[i + 1]; $('pNext').textContent = nx ? nx.text : '';
}

/* ---------- дорожка: сверху — фразы оригинала (синие), снизу — мои дубли (красные) ---------- */
function fitTl() { const r = tl.getBoundingClientRect(), d = Math.min(2, devicePixelRatio || 1); tl.width = Math.max(300, r.width * d); tl.height = 64 * d; }
addEventListener('resize', () => { if ($('scrStudio').classList.contains('on')) fitTl(); });
function drawTl() {
  if (!mixBuf || !$('scrStudio').classList.contains('on')) return; const W = tl.width, H = tl.height, T = dur(), h2 = H / 2, sync = +$('vSync').value / 1000, X = (t) => t / T * W;
  tg.fillStyle = '#0c0f14'; tg.fillRect(0, 0, W, H); tg.fillStyle = 'rgba(255,255,255,.05)'; tg.fillRect(0, h2, W, 1);
  phrases.forEach((p, i) => { tg.fillStyle = i === sel ? '#4fb3ff' : 'rgba(79,179,255,.45)'; tg.fillRect(X(p.s), H * .1, Math.max(2, X(p.e) - X(p.s) - 1), h2 - H * .16);
    if (p.take && p.take.out) { tg.fillStyle = i === sel ? '#ff6b7d' : 'rgba(255,48,72,.75)'; tg.fillRect(X(p.take.at + sync), h2 + H * .06, Math.max(2, X(p.take.out.duration) - 1), h2 - H * .16); } });
  if (recOn && recT0 != null && now() > recT0) { tg.fillStyle = '#ff3048'; tg.fillRect(X(recT0), h2 + H * .04, Math.max(2, X(now()) - X(recT0)), h2 - H * .1); }
  tg.fillStyle = '#fff'; tg.fillRect(X(now()) - 1, 0, 2, H);
}
tl.addEventListener('pointerdown', (e) => { if (recOn || counting) return; const r = tl.getBoundingClientRect(), t = (e.clientX - r.left) / r.width * dur();
  const i = phrases.findIndex((p) => t >= p.s - .1 && t <= p.e + .1); if (i >= 0) sel = i; const was = playing; if (was) pause(); pausedT = t; if (isVideo) vid.currentTime = t; if (was) play(t); renderPh(); });

/* ---------- список фраз ---------- */
function renderPh() {
  const done = phrases.filter((p) => p.take).length; $('tDone').textContent = phrases.length ? `${M.voiced} ${done} ${M.of} ${phrases.length}` : '';
  $('phrases').innerHTML = phrases.map((p, i) => `<div class="ph${i === sel ? ' sel' : ''}${p.take ? ' has' : ''}" data-i="${i}">
    <div class="st">${p.take ? '✓' : i + 1}</div><div class="tx"><b>${p.text ? esc(p.text) : `<span class="muted">${M.noText}</span>`}</b><small>${fmt(p.s)} – ${fmt(p.e)}</small>
    ${p.take && i === sel ? `<div class="fxrow">${Object.keys(M.fx).map((k) => `<button data-fx="${k}" class="${k === p.take.fx ? 'on' : ''}">${M.fx[k]}</button>`).join('')}</div>` : ''}</div>
    <div class="act"><button data-a="play" aria-label="play">▶</button>${p.take ? '<button data-a="del" aria-label="delete">🗑</button>' : ''}</div></div>`).join('')
    + `<p class="muted" style="text-align:center;margin-top:14px">${M.hint}</p>`;
  $('phrases').querySelectorAll('.ph').forEach((el) => { const i = +el.dataset.i, p = phrases[i];
    el.onclick = (e) => { if (e.target.closest('button')) return; selPh(i); };
    el.querySelector('[data-a=play]').onclick = () => { selPh(i, false); if (playing) pause(); play(Math.max(0, p.s - .5), p.e + .6); };
    const d = el.querySelector('[data-a=del]'); if (d) d.onclick = () => { p.take = null; renderPh(); drawTl(); };
    el.querySelectorAll('[data-fx]').forEach((b) => b.onclick = () => { p.take.fx = b.dataset.fx; render(p).then(renderPh); }); });
}

/* ---------- запись ---------- */
const WORKLET = `class R extends AudioWorkletProcessor { process(i) { const c = i[0]; if (c && c[0]) this.port.postMessage({ t: currentTime, d: c[0].slice() }); return true; } } registerProcessor('rec', R);`;
async function micOn() {
  if (mic) return true;
  try { const ns = $('tNs').checked, st = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: false, noiseSuppression: ns, autoGainControl: false, channelCount: 1 } });   /* без автоусиления браузера — иначе на Android «хрипит» */
    if (!recNode) { await ctx.audioWorklet.addModule(URL.createObjectURL(new Blob([WORKLET], { type: 'text/javascript' })));
      recNode = new AudioWorkletNode(ctx, 'rec'); const mute = ctx.createGain(); mute.gain.value = 0; recNode.connect(mute); mute.connect(ctx.destination);
      recNode.port.onmessage = (e) => { if (recOn && e.data.t - playT0 >= recT0 - .02) recChunks.push(e.data); }; }   /* пре-ролл не пишем */
    mic = ctx.createMediaStreamSource(st); mic.connect(recNode); return true;
  } catch (e) { alert(M.mic); return false; }
}
$('rec').onclick = async () => {
  AC(); if (recOn || counting) return recStop(); if (!(await micOn())) return;
  const p = phrases[sel], at = p ? p.s : now(), end = p ? p.e + .7 : null, pre = Math.min(2, at);   // фраза: с её начала до конца + 0,7 с (автостоп); без фраз — свободная запись с курсора
  recPh = p ? sel : -1; recChunks = []; recT0 = at; $('rec').classList.add('on'); counting = true; play(at - pre); stopAt = end; recOn = true;
  const c = $('count'); c.classList.remove('hide');
  (function cd() { if (!counting) return; const left = at - now(); if (left <= 0) { counting = false; c.classList.add('hide'); $('recdot').classList.remove('hide'); return; } c.textContent = Math.max(1, Math.ceil(left * 1.5)); requestAnimationFrame(cd); })();
};
function recStop() {
  const ch = recChunks; recChunks = []; recOn = false; counting = false; $('rec').classList.remove('on'); $('recdot').classList.add('hide'); $('count').classList.add('hide'); if (playing) pause();
  if (!ch.length) return; const n = ch.reduce((a, c) => a + c.d.length, 0); if (n < ctx.sampleRate * .3) return;
  const raw = new Float32Array(n); let o = 0; for (const c of ch) { raw.set(c.d, o); o += c.d.length; }
  const lat = (ctx.outputLatency || 0) + (ctx.baseLatency || 0), recAt = Math.max(0, ch[0].t - playT0 - lat);
  let p = phrases[recPh]; if (!p) { p = { s: recAt, e: recAt + n / ctx.sampleRate, text: '', free: true, take: null }; phrases.push(p); phrases.sort((a, b) => a.s - b.s); recPh = phrases.indexOf(p); }
  p.take = { raw, recAt, fx: p.take ? p.take.fx : 'none', out: null, at: recAt };
  render(p).then(() => { sel = recPh; if (recPh + 1 < phrases.length && !phrases[recPh + 1].take) selPh(recPh + 1); else renderPh(); drawTl(); });   // следующая фраза — сразу наготове
}
// дубль → обрезка тишины → подгонка под длину фразы → студийная цепочка и эффект
async function render(p) {
  const r = ctx.sampleRate, tk = p.take, [a, b] = DSP.trim(tk.raw, r); let d = tk.raw.subarray(a, b), at = tk.recAt + a / r;
  if ($('tFit').checked && !p.free && p.e > p.s) { const k = Math.max(.75, Math.min(1.35, (p.e - p.s) / (d.length / r)));
    if (Math.abs(k - 1) > .03) d = DSP.stretch(d, r, k); at = p.s; }   // ложится точно на место оригинальной фразы
  const buf = ctx.createBuffer(1, d.length, r); buf.copyToChannel(d, 0);
  tk.out = await DSP.fx(buf, tk.fx, { studio: $('tStudio').checked, amb: +$('vRoom').value / 100 }); tk.at = at; return tk;
}

/* ---------- 4. сохранить ---------- */
let prevURL = null, prevAu = null;
async function prepSave() {
  const done = phrases.filter((p) => p.take).length; $('sumTxt').textContent = phrases.length ? `${M.voiced} ${done} ${M.of} ${phrases.length}` : ''; $('outTxt').textContent = ''; $('outBarW').classList.add('hide');
  const v2 = $('vid2'); v2.parentNode.classList.toggle('hide', !isVideo); if (!isVideo) return;
  v2.src = vid.src; v2.muted = true; const mix = await renderMix(); if (prevURL) URL.revokeObjectURL(prevURL); if (prevAu) prevAu.pause();
  const au = prevAu = new Audio(prevURL = URL.createObjectURL(DSP.wav(mix)));   // предпросмотр итога: картинка + новый звук
  v2.onplay = () => { au.currentTime = v2.currentTime; au.play().catch(() => {}); }; v2.onpause = () => au.pause(); v2.onseeked = () => { au.currentTime = v2.currentTime; };
}
async function renderMix() {
  const r = ctx.sampleRate, T = dur(), o = new OfflineAudioContext(2, Math.ceil(T * r), r), sync = +$('vSync').value / 1000;
  const put = (buf, g, at) => { if (!buf || !g) return; const s = o.createBufferSource(), gn = o.createGain(); gn.gain.value = g; s.buffer = buf; s.connect(gn); gn.connect(o.destination); if (at >= 0) s.start(at); else s.start(0, -at); };
  put(bgBuf || mixBuf, vol('vBg'), 0); put(vocBuf, vol('vOrig'), 0); for (const p of phrases) if (p.take && p.take.out) put(p.take.out, vol('vMe'), p.take.at + sync);
  const out = await o.startRendering();
  if ($('tLoud').checked) { let sum = 0, n = 0; for (let c = 0; c < 2; c++) { const d = out.getChannelData(c); for (let i = 0; i < d.length; i += 4) { sum += d[i] * d[i]; n++; } }
    const g = Math.min(2.5, Math.pow(10, -18 / 20) / Math.max(1e-6, Math.sqrt(sum / Math.max(1, n)))); for (let c = 0; c < 2; c++) { const d = out.getChannelData(c); for (let i = 0; i < d.length; i++) d[i] *= g; } }
  DSP.limit(out, .89); return out;
}
function save(blob, name) {
  const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = name; document.body.appendChild(a); a.click(); a.remove();
  $('outTxt').textContent = M.saved; const f = new File([blob], name, { type: blob.type });
  if (navigator.canShare && navigator.canShare({ files: [f] })) { const b = document.createElement('button'); b.className = 'btn ghost'; b.style.marginTop = '10px'; b.textContent = M.share; b.onclick = () => navigator.share({ files: [f] }).catch(() => {}); $('outTxt').appendChild(b); }
}
const base = () => file.name.replace(/\.[^.]+$/, '') + '_dub';
$('bWav').onclick = async () => { save(DSP.wav(await renderMix()), base() + '.wav'); };
let ff = null;
async function ffLoad() {
  if (ff) return ff; $('outTxt').textContent = M.ffdl; $('outBarW').classList.remove('hide');
  await new Promise((ok, no) => { const s = document.createElement('script'); s.src = 'lib/ffmpeg.js'; s.onload = ok; s.onerror = no; document.head.appendChild(s); });
  const C = 'https://cdn.jsdelivr.net/npm/@ffmpeg/core@0.12.6/dist/esm/';   /* ESM: воркер ffmpeg.wasm — модульный */
  const blobURL = async (u, type, prog) => { const r = await fetch(u), tot = +r.headers.get('content-length') || 0, rd = r.body.getReader(), parts = []; let got = 0;
    for (;;) { const { done, value } = await rd.read(); if (done) break; parts.push(value); got += value.length; if (prog && tot) $('outBar').style.width = (got / tot * 100).toFixed(0) + '%'; }
    return URL.createObjectURL(new Blob(parts, { type })); };
  const f = new FFmpegWASM.FFmpeg();
  await f.load({ coreURL: await blobURL(C + 'ffmpeg-core.js', 'text/javascript'), wasmURL: await blobURL(C + 'ffmpeg-core.wasm', 'application/wasm', true), classWorkerURL: new URL('lib/814.ffmpeg.js', location.href).href });
  return (ff = f);
}
$('bVid').onclick = async () => {
  if (!isVideo) return save(DSP.wav(await renderMix()), base() + '.wav');
  $('bVid').disabled = true; keep(true);
  try {
    const a = DSP.wav(await renderMix()), f = await ffLoad(), ext = (file.name.match(/\.([a-z0-9]+)$/i) || [, 'mp4'])[1].toLowerCase();
    $('outTxt').textContent = M.mux; $('outBar').style.width = '0'; f.on('progress', ({ progress }) => { $('outBar').style.width = Math.min(100, progress * 100).toFixed(0) + '%'; });
    await f.writeFile('in.' + ext, new Uint8Array(await file.arrayBuffer())); await f.writeFile('a.wav', new Uint8Array(await a.arrayBuffer()));
    let out = 'out.mp4', rc = await f.exec(['-i', 'in.' + ext, '-i', 'a.wav', '-map', '0:v:0', '-map', '1:a:0', '-c:v', 'copy', '-c:a', 'aac', '-b:a', '192k', '-shortest', '-movflags', '+faststart', out]);
    if (rc !== 0) { out = 'out.mkv'; rc = await f.exec(['-i', 'in.' + ext, '-i', 'a.wav', '-map', '0:v:0', '-map', '1:a:0', '-c:v', 'copy', '-c:a', 'aac', '-b:a', '192k', '-shortest', out]); }   /* видео не влезло в MP4 без перекодирования */
    if (rc !== 0) throw new Error('ffmpeg ' + rc);
    const data = await f.readFile(out); save(new Blob([data.buffer], { type: out.endsWith('mp4') ? 'video/mp4' : 'video/x-matroska' }), base() + out.slice(3));
    for (const n of ['in.' + ext, 'a.wav', out]) try { await f.deleteFile(n); } catch (e) {}
  } catch (e) { $('outTxt').textContent = M.err + (e.message || e); }
  $('bVid').disabled = false; keep(false);
};

/* ---------- кэш подготовки (IndexedDB): то же видео второй раз — сразу ---------- */
const db = () => new Promise((ok, no) => { const r = indexedDB.open('dub', 2); r.onupgradeneeded = () => { if (!r.result.objectStoreNames.contains('sep')) r.result.createObjectStore('sep'); }; r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error); });
async function dbGet(k) { try { const d = await db(); return await new Promise((ok) => { const q = d.transaction('sep').objectStore('sep').get(k); q.onsuccess = () => ok(q.result || null); q.onerror = () => ok(null); }); } catch (e) { return null; } }
async function dbPut(k, v) { try { const d = await db(); const tx = d.transaction('sep', 'readwrite'), st = tx.objectStore('sep'); const all = st.getAllKeys(); all.onsuccess = () => { for (const x of all.result.slice(0, Math.max(0, all.result.length - 2))) st.delete(x); st.put(v, k); }; } catch (e) {} }   /* 3 последних видео */
const fromBuf = (b) => ({ r: b.sampleRate, l: b.getChannelData(0), rr: b.getChannelData(1) });
const toBuf = (o) => { const b = new AudioBuffer({ numberOfChannels: 2, length: o.l.length, sampleRate: o.r }); b.copyToChannel(o.l, 0); b.copyToChannel(o.rr, 1); return b; };

window.__dub = { get phrases() { return phrases; }, get sel() { return sel; }, get rec() { return { on: recOn, counting, n: recChunks.length, mic: !!mic, playing }; }, renderMix };   // для проверки
})();
