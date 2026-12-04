/* «Дубляж» 2.0 (Yompix, 6 дек 2026): студия озвучки на телефоне — по фразам, как в настоящем дубляже.
   Экраны: 1) выбрать видео → 2) подготовка (нейросети: убрать голоса — sep.worker.js, текст фраз — asr.worker.js) → 3) студия: фраза за фразой
   (суфлёр с текстом поверх видео, пре-ролл с отсчётом, автостоп в конце фразы, подгонка дубля под длину фразы) → 4) сохранить MP4/WAV.
   Звук: audio.js (DubDSP). Всё считается на устройстве. */
(() => {
'use strict';
const $ = (id) => document.getElementById(id), DSP = window.DubDSP;
const LANG = window.DUB_LANG || 'ru', I18 = (window.DUB_I18N || {})[LANG], D = I18 ? { [LANG]: I18.D } : {};   // тексты — i18n.js (13 языков), русский — в странице
const M = I18 ? I18.M : {
 char: 'Персонаж', chars: 'персонажей', all: 'Все', chHint: 'Цвет — это персонаж. Нейросеть ошиблась — нажми на имя у фразы.', trErr: 'перевод не загрузился — проверь интернет',
 prep: 'Подготовка', studio: 'Озвучка', save: 'Сохранить', phrases: 'фраз', of: 'из', noText: 'фраза без текста', cached: 'уже готово', err: 'Не получилось: ', long: 'Видео длиннее 10 минут — телефону может не хватить памяти.',
    mic: 'Нет доступа к микрофону. Разреши его в настройках браузера.', fx: { none: 'Обычный', low: 'Монстр', high: 'Высокий', radio: 'Рация', robot: 'Робот', echo: 'Эхо', hall: 'Зал' }, noAudio: 'Не удалось прочитать звук этого файла. Попробуй другое видео (MP4).',
    mux: 'Собираю видео…', net: 'Связь оборвалась. Нажми «Начать» ещё раз — скачанное не пропадёт, продолжит с того же места.', reenc: 'Перекодирую видео в MP4 (дольше, зато откроется везде)…', ffdl: 'Загружаю модуль видео (один раз, 32 МБ)…', saved: 'Сохранено! Файл — в «Загрузках».', share: 'Поделиться', voiced: 'Озвучено', hint: 'Выбери фразу и нажми 🎙 — отсчёт 3-2-1, и говори. Запись сама остановится в конце фразы.' };
if (D[LANG]) document.querySelectorAll('[data-t]').forEach((e) => { const v = D[LANG][e.dataset.t]; if (v) e.textContent = v; });
document.documentElement.lang = LANG; if (I18) document.title = I18.D.title + ' — Yompix';
if ('serviceWorker' in navigator && location.protocol === 'https:') navigator.serviceWorker.register('sw.js').then(() => { if (!window.crossOriginIsolated && !sessionStorage.getItem('dubCoi')) { sessionStorage.setItem('dubCoi', '1'); navigator.serviceWorker.ready.then(() => location.reload()); } }).catch(() => {});

const MODEL = ['model/Kim_Inst.onnx', 'https://huggingface.co/seanghay/uvr_models/resolve/main/Kim_Inst.onnx'], SR = 44100;
const LS = { get(k, d) { try { const v = localStorage.getItem('dub_' + k); return v == null ? d : JSON.parse(v); } catch (e) { return d; } }, set(k, v) { try { localStorage.setItem('dub_' + k, JSON.stringify(v)); } catch (e) {} } };
let ctx = null, file = null, isVideo = false, mixBuf = null, bgBuf = null, vocBuf = null, phrases = [], sel = -1, wakeLock = null;
let srcs = [], playT0 = 0, playing = false, pausedT = 0, mon = 'mix', stopAt = null;
let recMute = false, recOn = false, counting = false, recT0 = null, recChunks = [], mic = null, recNode = null, recPh = -1;
const vid = $('vid'), tl = $('tl'), tg = tl.getContext('2d');
const fmt = (t) => { t = Math.max(0, t); const m = Math.floor(t / 60), s = t - m * 60; return m + ':' + (s < 10 ? '0' : '') + s.toFixed(1); };
const keep = async (on) => { try { if (on && 'wakeLock' in navigator) wakeLock = await navigator.wakeLock.request('screen'); else if (!on && wakeLock) { wakeLock.release(); wakeLock = null; } } catch (e) {} };
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));

/* ---------- экраны ---------- */
const SCR = ['scrPick', 'scrPrep', 'scrStudio', 'scrSave'];
function show(id) {
  if (playing) pause(); pvStop(); SCR.forEach((s) => $(s).classList.toggle('on', s === id)); const i = SCR.indexOf(id);
  $('bBackScr').classList.toggle('hide', i === 0); $('bSet').classList.toggle('hide', i < 2); $('dock').classList.toggle('hide', id !== 'scrStudio');
  $('ttlSub').textContent = i === 0 ? ((D[LANG] || {}).sub || 'Студия озвучки в телефоне') : [M.prep, M.studio, M.save][i - 1] + (file ? ' · ' + file.name : '');
  if (id === 'scrStudio') { fitTl(); renderPh(); } scrollTo(0, 0);
}
$('bBackScr').onclick = () => { const i = SCR.findIndex((s) => $(s).classList.contains('on')); show(SCR[i === 3 ? 2 : i === 2 ? 1 : 0]); };
const setMon = (m) => { mon = m; document.querySelectorAll('#monSeg [data-mon]').forEach((x) => x.classList.toggle('on', x.dataset.mon === m)); setGains(); };
/* закрыли настройки — слушаем снова «Итог» (раньше «Оригинал» залипал, и казалось, что голоса не убраны) */
const sheetX = () => { $('sheet').classList.remove('on'); if (mon !== 'mix') setMon('mix'); };
$('bSet').onclick = () => $('sheet').classList.add('on'); $('bSetX').onclick = sheetX;
$('sheet').onclick = (e) => { if (e.target === $('sheet')) sheetX(); };
for (const id of ['vBg', 'vMe', 'vRoom', 'vSync']) { const v = LS.get(id, null); if (v != null) $(id).value = v; }   // настройки помнятся
/* 4 дек: «старые голоса» НЕ запоминаются — раз сдвинутый ползунок тихо добавлял оригинальные голоса в каждое видео */
for (const id of ['tFit', 'tStudio', 'tNs', 'tLoud', 'tHq', 'tDuck', 'oSep', 'oAsr']) { const v = LS.get(id, null); if (v != null) $(id).checked = v; }
$('oLang').value = LS.get('lang', 'auto');

/* ---------- звук: контекст, громкости ---------- */
let gBg, gOrig, gMe;
const AC = () => { if (!ctx) { ctx = new (window.AudioContext || window.webkitAudioContext)({ latencyHint: 'interactive' });
  gBg = ctx.createGain(); gOrig = ctx.createGain(); gMe = ctx.createGain(); const lim = ctx.createDynamicsCompressor(); lim.threshold.value = -3; lim.knee.value = 0; lim.ratio.value = 20; lim.attack.value = .003; lim.release.value = .15; lim.connect(ctx.destination);
  for (const g of [gBg, gOrig, gMe]) g.connect(lim); setGains(); } if (ctx.state === 'suspended') ctx.resume(); return ctx; };
const vol = (id) => +$(id).value / 100;
function setGains() { for (const id of ['vBg', 'vMe', 'vOrig', 'vRoom']) $(id + 'V').textContent = $(id).value + '%'; $('vOrig').closest('.sl').classList.toggle('warn', +$('vOrig').value > 0); $('vSyncV').textContent = $('vSync').value; if (!ctx) return;
  if (recMute) { gBg.gain.value = gOrig.gain.value = gMe.gain.value = 0; return; }   /* 4 дек: при записи динамик молчит — иначе фильм из динамика попадает в микрофон и в миксе звучит «как под водой» */
  gBg.gain.value = mon === 'orig' ? 1 : vol('vBg'); gOrig.gain.value = mon === 'orig' ? 1 : mon === 'bg' ? 0 : vol('vOrig'); gMe.gain.value = mon === 'mix' ? vol('vMe') : 0; }
setGains();
for (const id of ['vBg', 'vMe', 'vOrig', 'vRoom', 'vSync']) $(id).addEventListener('input', () => { if (id !== 'vOrig') LS.set(id, +$(id).value); setGains(); drawTl(); });
for (const id of ['tFit', 'tStudio', 'tNs', 'tLoud', 'tHq', 'tDuck', 'oSep', 'oAsr']) $(id).addEventListener('change', () => LS.set(id, $(id).checked));
$('oLang').onchange = () => LS.set('lang', $('oLang').value);
/* 4 дек: перевод фраз (суфлёр на языке озвучки) и персонажи по голосу */
const LC = { english: 'en', russian: 'ru', ukrainian: 'uk', japanese: 'ja', korean: 'ko', chinese: 'zh', spanish: 'es', german: 'de', french: 'fr', polish: 'pl', portuguese: 'pt', italian: 'it', turkish: 'tr' };
const SPK = ['#4fb3ff', '#ffb547', '#7be08f', '#ff6bd0', '#b48cff', '#ff7b54', '#4fe0d6', '#e8e05a', '#a0a8b8'], spkC = (k) => SPK[k % SPK.length];
let chf = -1;   /* фильтр списка: только этот персонаж (−1 — все) */
$('oTr').value = LS.get('tr', ['ru', 'uk', 'en', 'de', 'es', 'fr', 'it', 'pl', 'pt', 'tr', 'zh', 'ja', 'ko'].includes(LANG) ? LANG : '');
$('oTr').onchange = () => LS.set('tr', $('oTr').value);
const langVis = () => { $('langRow').classList.toggle('hide', !$('oAsr').checked); $('trRow').classList.toggle('hide', !$('oAsr').checked); }; $('oAsr').addEventListener('change', langVis); langVis();
let reT = 0; const reFxAll = () => { clearTimeout(reT); reT = setTimeout(() => phrases.forEach((p) => p.take && render(p)), 250); };
$('vRoom').addEventListener('change', reFxAll); $('tStudio').addEventListener('change', reFxAll); $('tFit').addEventListener('change', reFxAll);
$('tNs').addEventListener('change', () => { if (mic) { try { mic.mediaStream.getTracks().forEach((t) => t.stop()); } catch (e) {} mic.disconnect(); mic = null; } });
document.querySelectorAll('#monSeg [data-mon]').forEach((b) => b.onclick = () => setMon(b.dataset.mon));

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
  const doSep = $('oSep').checked, doAsr = $('oAsr').checked, k = key() + '|inst2|' + (doAsr ? $('oLang').value : '');   /* inst2 — новая нейросеть фона (4 дек): старые разделения не берём */
  $('pDl').classList.add('hide'); $('pSpk').classList.add('hide'); $('pTr').classList.add('hide'); $('pSep').classList.toggle('hide', !doSep); $('pAsr').classList.toggle('hide', !doAsr); $('pBar').style.width = '0';
  const c = await dbGet(k);
  try {
    if (doSep) { if (c && c.bg) { bgBuf = toBuf(c.bg); vocBuf = toBuf(c.voc); row('pSep', 'ok', M.cached); } else { row('pSep', 'run'); await separate(); row('pSep', 'ok', ''); } }
    else { bgBuf = mixBuf; vocBuf = null; }
    if (doAsr) { if (c && c.ph) { phrases = c.ph.map((p) => ({ s: p.s, e: p.e, text: p.text, spk: p.spk, tr: p.tr, take: null })); row('pAsr', 'ok', M.cached); } else { row('pAsr', 'run'); phrases = (await recognize()).map((p) => ({ ...p, take: null })); row('pAsr', 'ok', phrases.length + ' ' + M.phrases); } }
    else phrases = DSP.vad(vocBuf || mixBuf).map((p) => ({ ...p, take: null }));
    if (phrases.length >= 2 && !phrases.every((p) => p.spk != null)) { row('pSpk', 'run'); try { const sp = await speakers(); phrases.forEach((p, i) => { p.spk = sp[i]; }); row('pSpk', 'ok', (Math.max(...sp) + 1) + ' ' + M.chars); } catch (e) { row('pSpk', '', M.err + (e.message || e)); } }
    else if (phrases.length >= 2) row('pSpk', 'ok', M.cached);
    const tl = $('oTr').value, trL = c && c.trL;
    if (doAsr && tl && tl !== (LC[$('oLang').value] || asrLang) && phrases.some((p) => p.text)) { if (trL === tl && phrases.some((p) => p.tr)) row('pTr', 'ok', M.cached);
      else { row('pTr', 'run'); try { const tx = await translate(phrases.map((p) => p.text || ''), tl, LC[$('oLang').value] || asrLang || undefined); phrases.forEach((p, i) => { p.tr = tx[i] && tx[i].trim().toLowerCase() !== (p.text || '').trim().toLowerCase() ? tx[i] : ''; });   /* «само» и язык совпал — перевод не нужен */ row('pTr', 'ok', ''); } catch (e) { phrases.forEach((p) => { p.tr = ''; }); row('pTr', '', M.trErr); } } }
    else phrases.forEach((p) => { p.tr = ''; });
    if (doSep || doAsr) dbPut(k, { bg: doSep ? fromBuf(bgBuf) : null, voc: vocBuf ? fromBuf(vocBuf) : null, ph: doAsr ? phrases.map(({ s, e, text, spk, tr }) => ({ s, e, text, spk, tr })) : null, trL: tl });
    chf = -1;
    keep(false); sel = phrases.length ? 0 : -1; pausedT = sel >= 0 ? Math.max(0, phrases[0].s - .3) : 0; if (isVideo) vid.currentTime = pausedT; show('scrStudio');
  } catch (e) { keep(false); $('bGo').disabled = false; const m = String(e.message || e); row(doSep && !bgBuf ? 'pSep' : 'pAsr', '', /network|fetch|HTTP|load/i.test(m) ? M.net : M.err + m); }   /* обрыв связи — понятный текст; скачанное не пропадает */
};
async function separate() {
  const b44 = await resample(mixBuf, SR), w = new Worker('sep.worker.js?v=3'), L = b44.getChannelData(0).slice(), R = b44.getChannelData(1).slice();
  const res = await new Promise((ok) => { w.onmessage = (e) => { const d = e.data;
    if (d.t === 'dl') { row('pDl', 'run', Math.round(d.p * 100) + '%'); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'prog') { if (!$('pDl').classList.contains('hide')) row('pDl', 'ok', ''); const s = Math.round(d.eta); row('pSep', 'run', Math.round(d.p * 100) + '% · ~' + (s >= 90 ? Math.round(s / 60) + ' min' : s + ' s')); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'done' || d.t === 'err') ok(d); };
    w.postMessage({ model: MODEL, L, R, hq: $('tHq').checked ? 1 : 0, ortBase: new URLSearchParams(location.search).get('ortbase') || undefined }, [L.buffer, R.buffer]); });
  w.terminate(); if (res.t === 'err') throw new Error(res.msg);
  const mk = (a, b) => { const x = new AudioBuffer({ numberOfChannels: 2, length: a.length, sampleRate: SR }); x.copyToChannel(a, 0); x.copyToChannel(b, 1); return x; };
  bgBuf = await resample(mk(res.bgL, res.bgR), ctx.sampleRate); vocBuf = await resample(mk(res.vocL, res.vocR), ctx.sampleRate);
}
async function speakers() {   // кто говорит: отпечаток голоса каждой фразы → персонажи (spk.worker.js)
  const a16 = await resample(vocBuf || mixBuf, 16000, 1), w = new Worker('spk.worker.js?v=1', { type: 'module' });
  const res = await new Promise((ok) => { w.onmessage = (e) => { const d = e.data;
    if (d.t === 'dl' || d.t === 'prog') { row('pSpk', 'run', Math.round(d.p * 100) + '%'); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'done' || d.t === 'err') ok(d); };
    w.postMessage({ audio: a16.getChannelData(0), ph: phrases.map((p) => ({ s: p.s, e: p.e })), th: .25 }); });
  w.terminate(); if (res.t === 'err') throw new Error(res.msg); return res.spk;
}
async function translate(texts, tl, sl) {   // перевод через интернет: Google (без ключа), запасной — MyMemory. Уходит только текст фраз
  const gtx = async (q) => { const r = await fetch('https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=' + tl + '&dt=t&q=' + encodeURIComponent(q)); if (!r.ok) throw new Error('gtx ' + r.status); const j = await r.json(); return j[0].map((x) => x[0]).join(''); };
  const mm = async (q) => { const r = await fetch('https://api.mymemory.translated.net/get?langpair=' + (sl || 'en') + '|' + tl + '&q=' + encodeURIComponent(q)); const j = await r.json(); if (+j.responseStatus !== 200) throw new Error('mm ' + j.responseStatus); return j.responseData.translatedText; };
  const one = async (q) => { if (!q.trim()) return ''; try { return await gtx(q); } catch (e) { return await mm(q); } };
  const out = new Array(texts.length).fill(''); let i = 0;
  while (i < texts.length) { let j = i, len = 0; while (j < texts.length && (j === i || len + texts[j].length < 1200)) { len += texts[j].length + 1; j++; }
    const chunk = texts.slice(i, j).map((t) => t.replace(/\n/g, ' ')); let parts = null;
    try { parts = (await gtx(chunk.join('\n'))).split('\n'); } catch (e) {}
    if (!parts || parts.length !== chunk.length) { parts = []; for (const t of chunk) parts.push(await one(t)); }
    parts.forEach((x, k) => { out[i + k] = String(x || '').trim(); }); i = j; row('pTr', 'run', Math.round(i / texts.length * 100) + '%'); }
  return out;
}
let asrLang = null;   /* язык, который Whisper определил сам (код: ru, en…) */
const ASR_MODEL = 'onnx-community/whisper-small';   /* 4 дек: base → small (русский: ошибок 52 % → 11 %, украинский 60 % → 25 %) */
async function recognize() {   // Whisper по чистым голосам (если убраны) — точнее
  const a16 = await resample(vocBuf || mixBuf, 16000, 1), w = new Worker('asr.worker.js?v=5', { type: 'module' });
  const res = await new Promise((ok) => { w.onmessage = (e) => { const d = e.data;
    if (d.t === 'dl') { row('pDl', 'run', Math.round(d.p * 100) + '%'); $('pBar').style.width = (d.p * 100) + '%'; }
    else if (d.t === 'run') { if (!$('pDl').classList.contains('hide')) row('pDl', 'ok', ''); row('pAsr', 'run', '…'); $('pBar').style.width = '100%'; }
    else if (d.t === 'done' || d.t === 'err') ok(d); };
    w.postMessage({ audio: a16.getChannelData(0), lang: $('oLang').value === 'auto' ? null : $('oLang').value, model: ASR_MODEL }); });
  w.terminate(); if (res.t === 'err') throw new Error(res.msg); asrLang = res.lang || null;
  /* Whisper иногда «додумывает» в тишине и музыке: титры с YouTube и повторы одной фразы — убираем */
  const JUNK = /субтитр|dimatorzok|продолжение следует|thanks? for watching|subscribe|подпис(ыв)?айтесь|amara\.org|untertitel|sous-titr|字幕|ご視聴/i;
  res.segs = res.segs.filter((s, i, a) => !JUNK.test(s.text) && !(i && s.text === a[i - 1].text && s.s - a[i - 1].e < 1) && !/^[\s.,!?…♪-]*$/.test(s.text));
  // длинные куски (> 7 с) делим по паузам в голосе: дубль удобнее писать короткими фразами
  const out = [], v = vocBuf ? DSP.vad(vocBuf) : [];
  for (const s of res.segs) { let sub = v.filter((x) => x.e > s.s && x.s < s.e).map((x) => ({ s: x.s, e: x.e }));
    /* 4 дек: куски короче 1,6 с склеиваем с соседом — раньше фраза дробилась по слову («Security,» / «come» / «in.») */
    for (let i = 0; i < sub.length - 1;) { if (sub[i].e - sub[i].s < 1.6 || sub[i + 1].e - sub[i + 1].s < 1.6 || sub[i + 1].s - sub[i].e < .45) { sub[i].e = sub[i + 1].e; sub.splice(i + 1, 1); } else i++; }
    if (s.e - s.s <= 7 || sub.length < 2 || s.text.split(/\s+/).length < 6) { out.push(s); continue; }
    const words = s.text.split(/\s+/), tot = s.e - s.s; let wi = 0;
    sub.forEach((x, i) => { const a = Math.max(s.s, x.s), b = i === sub.length - 1 ? s.e : Math.min(s.e, x.e), n = i === sub.length - 1 ? words.length - wi : Math.max(1, Math.round(words.length * (b - a) / tot));
      out.push({ s: a, e: b, text: words.slice(wi, wi + n).join(' ') }); wi += n; }); }
  return out.filter((p) => p.text);
}

/* ---------- 3. студия: воспроизведение ---------- */
const dur = () => (bgBuf || mixBuf).duration;
const now = () => playing ? ctx.currentTime - playT0 : pausedT;
function stopSrc() { for (const s of srcs) try { s.stop(); } catch (e) {} srcs = []; }
/* 4 дек: пока звучит реплика оригинала, фон (музыка/шумы) тише на 5 дБ с плавными склейками 0,12 с —
   остатки старых голосов, которые нейросеть не дочистила, тонут под твоим голосом, как в настоящем дубляже */
const DUCK = Math.pow(10, -6 / 20), DUCK0 = Math.pow(10, -9 / 20), DR = .12, TAIL = .35;   /* под твоей репликой −6 дБ, под неозвученной −9 дБ; хвост 0,35 с — эхо голоса */
function duck(param, base, from) {
  param.setValueAtTime(1, base); let last = base;
  for (const p of phrases) {
    if (p.e + TAIL + DR < from) continue;
    const g = p.take && p.take.out ? DUCK : DUCK0, a = base + (p.s - .1 - from), b = base + (p.e + TAIL - from);
    if (a - DR > last) { param.setValueAtTime(1, a - DR); param.linearRampToValueAtTime(g, a); } else param.setValueAtTime(g, Math.max(last, base));
    param.setValueAtTime(g, Math.max(b, last)); param.linearRampToValueAtTime(1, Math.max(b, last) + DR); last = Math.max(b, last) + DR;
  }
}
function startAudio(t) {
  stopSrc(); const at = ctx.currentTime + .06; playT0 = at - t; const sync = +$('vSync').value / 1000;
  const add = (buf, g, start, off) => { if (!buf) return; const s = ctx.createBufferSource(); s.buffer = buf; s.connect(g); s.start(Math.max(at, at + start - t), Math.max(0, off)); srcs.push(s); };
  if (bgBuf && $('tDuck').checked) { const dk = ctx.createGain(); dk.connect(gBg); duck(dk.gain, at, t); srcs.push({ stop() { try { dk.disconnect(); } catch (e) {} } }); add(bgBuf, dk, t, t); } else add(bgBuf || mixBuf, gBg, t, t);
  add(vocBuf, gOrig, t, t);
  for (const p of phrases) if (p.take && p.take.out) { const st = p.take.at + sync; if (st + p.take.out.duration > t) add(p.take.out, gMe, Math.max(t, st), t - st); }
}
function play(from, until) {
  AC(); const t = Math.max(0, from != null ? from : now()); stopAt = until ?? null;
  if (isVideo) { vid.currentTime = t; const pr = vid.play(); if (pr) pr.catch(() => {}); }
  startAudio(t); playing = true; $('bPlay').textContent = '⏸';
}
function pause() { if (!playing) return; pausedT = now(); playing = false; stopSrc(); if (isVideo) { vid.pause(); vid.playbackRate = 1; } $('bPlay').textContent = '▶'; stopAt = null; if (recOn || counting) recStop(); }
$('bPlay').onclick = () => { if (playing) pause(); else play(); };
function selPh(i, seekTo = true) { sel = i; if (seekTo && phrases[i]) { if (playing) pause(); pausedT = Math.max(0, phrases[i].s - .3); if (isVideo) vid.currentTime = pausedT; } renderPh(); drawTl(); const el = document.querySelector(`.ph[data-i="${i}"]`); if (el && el.scrollIntoView) el.scrollIntoView({ block: 'nearest', behavior: 'smooth' }); }
$('bPrev').onclick = () => { if (phrases.length) selPh(Math.max(0, sel - 1)); else { pausedT = Math.max(0, now() - 5); if (isVideo) vid.currentTime = pausedT; } };
$('bNext').onclick = () => { if (phrases.length) selPh(Math.min(phrases.length - 1, sel + 1)); else { pausedT = Math.min(dur(), now() + 5); if (isVideo) vid.currentTime = pausedT; } };
$('bDone').onclick = () => { show('scrSave'); prepSave(); };
(function tick() {
  if (playing) { const t = now();
    /* 4 дек: часы — звук, картинка догоняет. Раньше при отставании видео перезапускался звук — щелчки и «ломаный» монтаж */
    if (isVideo && !vid.seeking && vid.readyState >= 2) { const dr = vid.currentTime - t; if (Math.abs(dr) > .3) vid.currentTime = t; else vid.playbackRate = Math.abs(dr) > .04 ? (dr > 0 ? .97 : 1.03) : 1; }
    if (recOn && stopAt != null && t >= stopAt) recStop(); else if (!recOn && !counting && stopAt != null && t >= stopAt) pause();
    if (playing && t >= dur() - .02) { pause(); pausedT = 0; } }
  if (mixBuf && $('scrStudio').classList.contains('on')) { $('tNow').textContent = fmt(now()); $('tAll').textContent = fmt(dur()); promptUpd(); drawTl(); }
  requestAnimationFrame(tick);
})();
// суфлёр: текущая фраза поверх видео, пройденная часть — белым (как караоке), ниже — следующая
function promptUpd() {
  const t = now(), has = phrases.some((p) => p.text); $('prompt').classList.toggle('hide', !has); if (!has) return;
  let i = phrases.findIndex((p) => t >= p.s - .25 && t <= p.e + .2); if (i < 0) i = (recOn || counting) && recPh >= 0 ? recPh : sel;
  const p = phrases[i]; if (!p) { $('pText').textContent = ''; $('pOrig').textContent = ''; $('pNext').textContent = ''; return; }
  const tx = p.tr || p.text || '', k = Math.max(0, Math.min(1, (t - p.s) / Math.max(.1, p.e - p.s))), n = Math.round(tx.length * k);
  const html = (p.spk != null ? `<i style="background:${spkC(p.spk)}"></i>` : '') + `<span>${esc(tx.slice(0, n))}</span>${esc(tx.slice(n))}`;
  if ($('pText').innerHTML !== html) $('pText').innerHTML = html; const o = p.tr ? p.text : ''; if ($('pOrig').textContent !== o) $('pOrig').textContent = o;
  const nx = phrases[i + 1]; $('pNext').textContent = nx ? (nx.spk != null && nx.spk !== p.spk ? '● ' : '') + (nx.tr || nx.text) : '';
}

/* ---------- дорожка: сверху — фразы оригинала (синие), снизу — мои дубли (красные) ---------- */
function fitTl() { const r = tl.getBoundingClientRect(), d = Math.min(2, devicePixelRatio || 1); tl.width = Math.max(300, r.width * d); tl.height = 64 * d; }
addEventListener('resize', () => { if ($('scrStudio').classList.contains('on')) fitTl(); });
function drawTl() {
  if (!mixBuf || !$('scrStudio').classList.contains('on')) return; const W = tl.width, H = tl.height, T = dur(), h2 = H / 2, sync = +$('vSync').value / 1000, X = (t) => t / T * W;
  tg.fillStyle = '#0c0f14'; tg.fillRect(0, 0, W, H); tg.fillStyle = 'rgba(255,255,255,.05)'; tg.fillRect(0, h2, W, 1);
  phrases.forEach((p, i) => { tg.fillStyle = p.spk != null ? spkC(p.spk) : '#4fb3ff'; tg.globalAlpha = i === sel ? 1 : .5; tg.fillRect(X(p.s), H * .1, Math.max(2, X(p.e) - X(p.s) - 1), h2 - H * .16); tg.globalAlpha = 1;
    if (p.take && p.take.out) { tg.fillStyle = i === sel ? '#ff6b7d' : 'rgba(255,48,72,.75)'; tg.fillRect(X(p.take.at + sync), h2 + H * .06, Math.max(2, X(p.take.out.duration) - 1), h2 - H * .16); } });
  if (recOn && recT0 != null && now() > recT0) { tg.fillStyle = '#ff3048'; tg.fillRect(X(recT0), h2 + H * .04, Math.max(2, X(now()) - X(recT0)), h2 - H * .1); }
  tg.fillStyle = '#fff'; tg.fillRect(X(now()) - 1, 0, 2, H);
}
tl.addEventListener('pointerdown', (e) => { if (recOn || counting) return; const r = tl.getBoundingClientRect(), t = (e.clientX - r.left) / r.width * dur();
  const i = phrases.findIndex((p) => t >= p.s - .1 && t <= p.e + .1); if (i >= 0) sel = i; const was = playing; if (was) pause(); pausedT = t; if (isVideo) vid.currentTime = t; if (was) play(t); renderPh(); });

/* ---------- список фраз ---------- */
function renderPh() {
  const done = phrases.filter((p) => p.take).length; $('tDone').textContent = phrases.length ? `${M.voiced} ${done} ${M.of} ${phrases.length}` : '';
  const nS = phrases.reduce((m, p) => Math.max(m, p.spk != null ? p.spk + 1 : 0), 0);
  $('chars').classList.toggle('hide', nS < 2);
  if (nS >= 2) { $('chars').innerHTML = `<button class="${chf < 0 ? 'on' : ''}" data-c="-1" style="--spk:var(--tx)">${M.all} · ${phrases.length}</button>` + Array.from({ length: nS }, (_, k) => `<button class="${chf === k ? 'on' : ''}" data-c="${k}" style="--spk:${spkC(k)}"><i></i>${M.char} ${k + 1} · ${phrases.filter((p) => p.spk === k).length}</button>`).join('') + `<small>${M.chHint}</small>`;
    $('chars').querySelectorAll('button').forEach((b) => b.onclick = () => { chf = +b.dataset.c; renderPh(); }); }
  $('phrases').innerHTML = phrases.map((p, i) => chf >= 0 && p.spk !== chf ? '' : `<div class="ph${i === sel ? ' sel' : ''}${p.take ? ' has' : ''}" data-i="${i}"${p.spk != null ? ` style="--spk:${spkC(p.spk)}"` : ''}>
    <div class="st">${p.take ? '✓' : i + 1}</div><div class="tx">${p.spk != null && nS >= 2 ? `<button class="who" data-a="who">${M.char} ${p.spk + 1}</button>` : ''}<b>${(p.tr || p.text) ? esc(p.tr || p.text) : `<span class="muted">${M.noText}</span>`}</b>${p.tr ? `<span class="orig">${esc(p.text)}</span>` : ''}<small>${fmt(p.s)} – ${fmt(p.e)}</small>
    ${p.take && i === sel ? `<div class="fxrow">${Object.keys(M.fx).map((k) => `<button data-fx="${k}" class="${k === p.take.fx ? 'on' : ''}">${M.fx[k]}</button>`).join('')}</div>` : ''}</div>
    <div class="act"><button data-a="play" aria-label="play">▶</button>${p.take ? '<button data-a="del" aria-label="delete">🗑</button>' : ''}</div></div>`).join('')
    + `<p class="muted" style="text-align:center;margin-top:14px">${M.hint}</p>`;
  $('phrases').querySelectorAll('.ph').forEach((el) => { const i = +el.dataset.i, p = phrases[i];
    el.onclick = (e) => { if (e.target.closest('button')) return; selPh(i); };
    el.querySelector('[data-a=play]').onclick = () => { selPh(i, false); if (playing) pause(); play(Math.max(0, p.s - .5), p.e + .6); };
    const d = el.querySelector('[data-a=del]'); if (d) d.onclick = () => { p.take = null; renderPh(); drawTl(); };
    const wb = el.querySelector('[data-a=who]'); if (wb) wb.onclick = () => { p.spk = (p.spk + 1) % (nS + 1); renderPh(); drawTl(); };   /* нейросеть ошиблась — следующий персонаж (или новый) */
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
  recPh = p ? sel : -1; recChunks = []; recT0 = at; recMute = !$('tHp').checked; setGains(); $('rec').classList.add('on'); counting = true; play(at - pre); stopAt = end; recOn = true;
  const c = $('count'); c.classList.remove('hide');
  (function cd() { if (!counting) return; const left = at - now(); if (left <= 0) { counting = false; c.classList.add('hide'); $('recdot').classList.remove('hide'); return; } c.textContent = Math.max(1, Math.ceil(left * 1.5)); requestAnimationFrame(cd); })();
};
function recStop() {
  const ch = recChunks; recChunks = []; recOn = false; counting = false; recMute = false; setGains(); $('rec').classList.remove('on'); $('recdot').classList.add('hide'); $('count').classList.add('hide'); if (playing) pause();
  if (!ch.length) return; const n = ch.reduce((a, c) => a + c.d.length, 0); if (n < ctx.sampleRate * .3) return;
  const raw = new Float32Array(n); let o = 0; for (const c of ch) { raw.set(c.d, o); o += c.d.length; }
  const lat = (ctx.outputLatency || 0) + (ctx.baseLatency || 0), recAt = Math.max(0, ch[0].t - playT0 - lat);
  let p = phrases[recPh]; if (!p) { p = { s: recAt, e: recAt + n / ctx.sampleRate, text: '', free: true, take: null }; phrases.push(p); phrases.sort((a, b) => a.s - b.s); recPh = phrases.indexOf(p); }
  p.take = { raw, recAt, fx: p.take ? p.take.fx : 'none', out: null, at: recAt };
  render(p).then(() => { sel = recPh; if (recPh + 1 < phrases.length && !phrases[recPh + 1].take) selPh(recPh + 1); else renderPh(); drawTl(); });   // следующая фраза — сразу наготове
}
/* громкость звучащей части (верхняя половина кадров 50 мс по энергии) — тишина и паузы не в счёт */
function actRms(buf, t0, t1) { const r = buf.sampleRate, F = Math.round(r * .05), a = Math.max(0, Math.floor(t0 * r)), b = Math.min(buf.length, Math.ceil(t1 * r)), e = [];
  for (let i = a; i + F <= b; i += F) { let s = 0; for (let c = 0; c < buf.numberOfChannels; c++) { const d = buf.getChannelData(c); for (let j = i; j < i + F; j += 2) s += d[j] * d[j]; } e.push(s / (F / 2) / buf.numberOfChannels); }
  if (!e.length) return 0; e.sort((x, y) => y - x); const k = Math.max(1, Math.ceil(e.length / 2)); let s = 0; for (let i = 0; i < k; i++) s += e[i]; return Math.sqrt(s / k); }
// дубль → обрезка тишины → подгонка под длину фразы → студийная цепочка и эффект
async function render(p) {
  const r = ctx.sampleRate, tk = p.take, [a, b] = DSP.trim(tk.raw, r); let d = tk.raw.subarray(a, b), at = tk.recAt + a / r;
  if ($('tFit').checked && !p.free && p.e > p.s) { const k = Math.max(.75, Math.min(1.35, (p.e - p.s) / (d.length / r)));
    if (Math.abs(k - 1) > .03) d = DSP.stretch(d, r, k); at = p.s; }   // ложится точно на место оригинальной фразы
  const buf = ctx.createBuffer(1, d.length, r); buf.copyToChannel(d, 0);
  tk.out = await DSP.fx(buf, tk.fx, { studio: $('tStudio').checked, amb: +$('vRoom').value / 100 }); tk.at = at;
  /* 4 дек: громкость дубля — как у голоса оригинала в этой фразе (шёпот остаётся шёпотом, крик — криком), как в настоящем дубляже */
  if (vocBuf && !p.free && p.e > p.s) { const o = actRms(vocBuf, p.s, p.e), m = actRms(tk.out, 0, tk.out.duration);
    if (o > 1e-4 && m > 1e-4) { const g = Math.max(.25, Math.min(1.6, o / m * 1.12)), d = tk.out.getChannelData(0); for (let i = 0; i < d.length; i++) d[i] *= g; } }
  return tk;
}

/* ---------- 4. сохранить ---------- */
/* 4 дек: предпросмотр итога — свой плеер. Раньше был обычный видеоплеер: нажал в нём звук — играла ОРИГИНАЛЬНАЯ дорожка со всеми голосами
   поверх озвучки и расходилась с ней. Теперь картинка всегда без звука, звук — только готовый микс, часы — звук, картинка догоняет. */
let pvMix = null, pvSrc = null, pvT0 = 0, pvOn = false, pvAt = 0;
const v2 = $('vid2');
const pvNow = () => pvOn ? ctx.currentTime - pvT0 : pvAt;
function pvStop() { if (pvSrc) { try { pvSrc.stop(); } catch (e) {} pvSrc = null; } if (pvOn) pvAt = pvNow(); pvOn = false; v2.pause(); v2.playbackRate = 1; $('pvPlay').textContent = '▶'; }
function pvPlay(t) { if (!pvMix) return; AC(); pvStop(); t = Math.max(0, Math.min(pvMix.duration - .05, t)); const s = ctx.createBufferSource(); s.buffer = pvMix; s.connect(ctx.destination);
  const at = ctx.currentTime + .08; s.start(at, t); pvSrc = s; pvT0 = at - t; pvOn = true; $('pvPlay').textContent = '⏸';
  if (isVideo) { v2.muted = true; v2.currentTime = t; const pr = v2.play(); if (pr) pr.catch(() => {}); } }
$('pvPlay').onclick = () => { if (pvOn) pvStop(); else pvPlay(pvAt >= (pvMix ? pvMix.duration - .1 : 0) ? 0 : pvAt); };
$('pvSeek').oninput = () => { const t = +$('pvSeek').value / 1000 * (pvMix ? pvMix.duration : 0); if (pvOn) pvPlay(t); else { pvAt = t; if (isVideo) v2.currentTime = t; } };
(function pvTick() {
  if (pvMix && $('scrSave').classList.contains('on')) { const t = pvNow();
    if (pvOn) { if (t >= pvMix.duration - .03) { pvStop(); pvAt = 0; }
      else if (isVideo && !v2.seeking && v2.readyState >= 2) { const dr = v2.currentTime - t; if (Math.abs(dr) > .3) v2.currentTime = t; else v2.playbackRate = Math.abs(dr) > .04 ? (dr > 0 ? .97 : 1.03) : 1; } }
    $('pvSeek').value = Math.round(t / pvMix.duration * 1000); $('pvTime').textContent = fmt(t) + ' / ' + fmt(pvMix.duration); }
  requestAnimationFrame(pvTick);
})();
async function prepSave() {
  const done = phrases.filter((p) => p.take).length; $('sumTxt').textContent = phrases.length ? `${M.voiced} ${done} ${M.of} ${phrases.length}` : ''; $('outTxt').textContent = ''; $('outBarW').classList.add('hide');
  v2.parentNode.classList.toggle('hide', !isVideo); if (isVideo && v2.src !== vid.src) v2.src = vid.src; v2.muted = true;
  pvMix = null; pvAt = 0; $('pv').classList.add('busy'); pvMix = await renderMix(); $('pv').classList.remove('busy');
}
async function renderMix() {
  const r = ctx.sampleRate, T = dur(), o = new OfflineAudioContext(2, Math.ceil(T * r), r), sync = +$('vSync').value / 1000;
  const put = (buf, g, at) => { if (!buf || !g) return; const s = o.createBufferSource(), gn = o.createGain(); gn.gain.value = g; s.buffer = buf; s.connect(gn); gn.connect(o.destination); if (at >= 0) s.start(at); else s.start(0, -at); };
  if (bgBuf && $('tDuck').checked) { const s = o.createBufferSource(), gn = o.createGain(), dk = o.createGain(); gn.gain.value = vol('vBg'); s.buffer = bgBuf; s.connect(dk); dk.connect(gn); gn.connect(o.destination); duck(dk.gain, 0, 0); s.start(0); }
  else put(bgBuf || mixBuf, vol('vBg'), 0);
  put(vocBuf, vol('vOrig'), 0); for (const p of phrases) if (p.take && p.take.out) put(p.take.out, vol('vMe'), p.take.at + sync);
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
$('bWav').onclick = async () => { save(DSP.wav(pvMix || await renderMix()), base() + '.wav'); };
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
  pvStop(); if (!isVideo) return save(DSP.wav(pvMix || await renderMix()), base() + '.wav');
  $('bVid').disabled = true; keep(true);
  try {
    const a = DSP.wav(pvMix || await renderMix()), f = await ffLoad(), ext = (file.name.match(/\.([a-z0-9]+)$/i) || [, 'mp4'])[1].toLowerCase();
    $('outTxt').textContent = M.mux; $('outBar').style.width = '0'; if (!f.__p) { f.__p = 1; f.on('progress', ({ progress }) => { $('outBar').style.width = Math.max(0, Math.min(100, progress * 100)).toFixed(0) + '%'; }); }
    await f.writeFile('in.' + ext, new Uint8Array(await file.arrayBuffer())); await f.writeFile('a.wav', new Uint8Array(await a.arrayBuffer()));
    /* картинка копируется как есть (без потери качества); звук — только новый микс. Не влезла в MP4 (WebM, старые кодеки) —
       4 дек: перекодируем в H.264 MP4, который играет любой телефон (раньше получался MKV, а его многие телефоны не открывают) */
    const out = 'out.mp4', A = ['-i', 'in.' + ext, '-i', 'a.wav', '-map', '0:v:0', '-map', '1:a:0', '-c:a', 'aac', '-b:a', '192k', '-ac', '2', '-shortest', '-movflags', '+faststart'];
    let rc = /^(mp4|mov|m4v)$/.test(ext) ? await f.exec([...A.slice(0, 8), '-c:v', 'copy', ...A.slice(8), out]) : 1;
    if (rc !== 0) { $('outTxt').textContent = M.reenc; $('outBar').style.width = '0'; rc = await f.exec([...A.slice(0, 8), '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '20', '-pix_fmt', 'yuv420p', ...A.slice(8), out]); }
    if (rc !== 0) throw new Error('ffmpeg ' + rc);
    const data = await f.readFile(out); save(new Blob([data.buffer], { type: 'video/mp4' }), base() + '.mp4');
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

window.__dub = { get phrases() { return phrases; }, a16: async () => (await resample(vocBuf || mixBuf, 16000, 1)).getChannelData(0), get sel() { return sel; }, get rec() { return { on: recOn, counting, n: recChunks.length, mic: !!mic, playing }; }, renderMix };   // для проверки
})();
