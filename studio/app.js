/* Сайт Yompix Games: пиксельный фон, заставка, витрина с пиксельной сменой слайдов, библиотека, страница проекта, поддержка. */
(() => {
  /* ---------- язык по стране (часовой пояс устройства, без запросов в интернет) ----------
     Украина — украинский и русский; Россия — только русский; Казахстан и другие страны СНГ — свой язык и русский;
     все остальные страны — английский. Проверка: ?region=ua|ru|kz|by|kg|uz|tj|tm|am|az|md|en */
  const TZ = {
    ua: ['Europe/Kiev', 'Europe/Kyiv', 'Europe/Uzhgorod', 'Europe/Zaporozhye', 'Europe/Simferopol'],
    ru: ['Europe/Moscow', 'Europe/Kaliningrad', 'Europe/Samara', 'Europe/Volgograd', 'Europe/Saratov', 'Europe/Ulyanovsk', 'Europe/Astrakhan',
      'Europe/Kirov', 'Asia/Yekaterinburg', 'Asia/Omsk', 'Asia/Novosibirsk', 'Asia/Barnaul', 'Asia/Tomsk', 'Asia/Novokuznetsk', 'Asia/Krasnoyarsk',
      'Asia/Irkutsk', 'Asia/Chita', 'Asia/Yakutsk', 'Asia/Khandyga', 'Asia/Vladivostok', 'Asia/Ust-Nera', 'Asia/Magadan', 'Asia/Sakhalin',
      'Asia/Srednekolymsk', 'Asia/Kamchatka', 'Asia/Anadyr'],
    kz: ['Asia/Almaty', 'Asia/Qostanay', 'Asia/Aqtobe', 'Asia/Aqtau', 'Asia/Atyrau', 'Asia/Oral', 'Asia/Qyzylorda'],
    by: ['Europe/Minsk'], kg: ['Asia/Bishkek'], uz: ['Asia/Tashkent', 'Asia/Samarkand'], tj: ['Asia/Dushanbe'], tm: ['Asia/Ashgabat'],
    am: ['Asia/Yerevan'], az: ['Asia/Baku'], md: ['Europe/Chisinau'],
  };
  /* язык страны → [код, подпись на переключателе]; второй язык везде русский */
  const NATIVE = { ua: ['uk', 'UA'], kz: ['kk', 'KZ'], by: ['be', 'BY'], kg: ['ky', 'KG'], uz: ['uz', 'UZ'], tj: ['tg', 'TJ'], tm: ['tk', 'TM'], am: ['hy', 'AM'], az: ['az', 'AZ'], md: ['ro', 'MD'] };
  const BY_LANG = { uk: 'ua', kk: 'kz', be: 'by', ky: 'kg', uz: 'uz', tg: 'tj', tk: 'tm', hy: 'am', az: 'az', ro: 'md', ru: 'ru' };
  function region() {
    const forced = new URLSearchParams(location.search).get('region');
    if (forced && (TZ[forced] || forced === 'en')) return forced;
    let tz = '';
    try { tz = Intl.DateTimeFormat().resolvedOptions().timeZone || ''; } catch (e) { /* старый браузер */ }
    for (const r in TZ) if (TZ[r].indexOf(tz) >= 0) return r;
    if (tz) return 'en';
    return BY_LANG[(navigator.language || 'en').slice(0, 2)] || 'en';   // часового пояса нет — по языку браузера
  }
  const REGION = region();
  // 8 дек (владелец: «сайт под разные страны»): вне СНГ — язык телефона/браузера посетителя (13 языков, i18n-world*.js) + кнопка EN
  const WORLD_L = { de: 'DE', es: 'ES', fr: 'FR', it: 'IT', pl: 'PL', pt: 'PT', tr: 'TR', zh: '中文', ja: '日本語', ko: '한국어' };
  // 16 дек: язык — сначала выбранный вручную, потом язык браузера (любой из поддерживаемых), и только потом страна по часовому поясу
  const L_NAME = { ru: 'Русский', uk: 'Українська', en: 'English', de: 'Deutsch', es: 'Español', fr: 'Français', it: 'Italiano', pt: 'Português', pl: 'Polski', tr: 'Türkçe',
    zh: '中文', ja: '日本語', ko: '한국어', kk: 'Қазақша', be: 'Беларуская', ky: 'Кыргызча', uz: 'Oʻzbekcha', tg: 'Тоҷикӣ', tk: 'Türkmençe', hy: 'Հայերեն', az: 'Azərbaycanca', ro: 'Română' };
  const L_SHORT = { ru: 'RU', uk: 'UA', en: 'EN', kk: 'KZ', be: 'BY', ky: 'KG', uz: 'UZ', tg: 'TJ', tk: 'TM', hy: 'AM', az: 'AZ', ro: 'MD', ...WORLD_L };
  const loaded = (c) => c === 'ru' || c === 'uk' || c === 'en' || !!(window.WORLD && window.WORLD[c]) || !!(UI.nav_projects && UI.nav_projects[c]);
  const qLang = new URLSearchParams(location.search).get('lang');
  let saved = null; try { saved = localStorage.getItem('yg_lang'); } catch (e) { /* хранилище запрещено — сайт всё равно работает */ }
  const navLangs = (navigator.languages || [navigator.language || '']).map((x) => String(x).slice(0, 2).toLowerCase());
  const regLang = REGION === 'ru' ? 'ru' : NATIVE[REGION] ? NATIVE[REGION][0] : 'en';
  let lang = [qLang, saved].concat(navLangs, [regLang, 'en']).find((c) => c && L_NAME[c] && loaded(c)) || 'en';
  // на переключателе: свой язык, языки браузера, язык страны, EN и RU; остальные — в списке «все языки»
  const LANGS = [...new Set([lang].concat(navLangs.filter((c) => L_NAME[c]), [regLang, 'en', 'ru']))].map((c) => [c, L_SHORT[c] || c.toUpperCase()]);

  if (UI.foot_fonts) UI.foot_fonts = 'Yompix Display · Yompix Pixel · Inter (SIL OFL)';
  const REDUCED = window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches;
  let cat = 'all';
  let slide = 0;
  let timer = null;
  let sponsors = null;
  const $ = (s, el) => (el || document).querySelector(s);
  const has = (v) => v !== undefined && v !== null;
  const T = (o) => (o && typeof o === 'object' && !Array.isArray(o) ? (has(o[lang]) ? o[lang] : has(o.en) ? o.en : '') : has(o) ? o : '');
  // 16 дек: тексты поддержки и о студии (pro-i18n.js) главнее старых переводов; нет языка — английский
  // 17 дек: русский, украинский и белорусский тексты на «вы» (VY_TXT в pro-i18n.js) главнее старых
  const t = (k) => { const p = window.PRO_TXT && window.PRO_TXT[k]; if (p) return typeof p === 'string' ? p : has(p[lang]) ? p[lang] : p.en; const v = window.VY_TXT && window.VY_TXT[k]; return v && has(v[lang]) ? v[lang] : T(UI[k]); };
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const P = (id) => PROJECTS.filter((p) => p.id === id)[0];
  let FEAT = PROJECTS.filter((p) => p.featured && p.cat !== 'mods');
  // английские названия (Hush Till Six, LANTERN…) — английские правила заглавных букв (иначе в азербайджанском i → İ)
  const nl = (p) => (typeof p.name === 'string' ? ' lang="en"' : '');
  const pad2 = (n) => (n < 10 ? '0' : '') + n;
  const DL = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="square"><path d="M12 4v11m0 0-4.5-4.5M12 15l4.5-4.5M5 20h14"/></svg>';
  const GO = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="square"><path d="M7 17 17 7m0 0H8m9 0v9"/></svg>';

  /* ---------- нарисованные обложки ---------- */
  function novoName() {
    const n = String(T(P('novograd').name)).split(':');
    return [n[0].trim(), (n[1] || '').trim().toLowerCase()];
  }
  /* 4 дек: картинки с текстом — на языке гостя; нет такого — для СНГ русские, для остальных английские, а если английских нет — рисунок без текста */
  const CIS_L = ['ru', 'uk', 'kk', 'be', 'ky', 'uz', 'tg', 'tk', 'hy', 'az'];
  const keyOf = (p) => (p.keyByLang ? p.keyByLang[lang] || (CIS_L.indexOf(lang) >= 0 ? p.keyByLang.ru : p.keyByLang.en) || null : p.key);
  const BOOST_TO = { ru: 'Новая игра', uk: 'Нова гра', be: 'Новая гульня', kk: 'Жаңа ойын', de: 'Neues Spiel', es: 'Nueva partida', fr: 'Nouvelle partie', it: 'Nuova partita', pt: 'Novo jogo', pl: 'Nowa gra', tr: 'Yeni oyun', zh: '新游戏', ja: 'ニューゲーム', ko: '새 게임', az: 'Yeni oyun', uz: 'Yangi oʻyin' };
  function art(kind) {
    if (kind === 'novograd') {
      const h = [38, 62, 48, 80, 55, 92, 66, 44, 74, 58, 86, 50, 70, 40];
      return '<div class="art art-novograd"><div class="city">' + h.map((x) => '<i style="height:' + x + '%"></i>').join('') +
        '</div><div class="water"></div><div class="rain"></div><div class="neon">' + esc(novoName()[0]) +
        '<small>' + esc(novoName()[1]) + '</small></div></div>';
    }
    if (kind === 'vpn') {
      return '<div class="art art-vpn"><div class="globe"></div><svg viewBox="0 0 100 120" fill="none"><path d="M50 4 92 20v34c0 30-19 51-42 62C27 105 8 84 8 54V20Z" fill="#111" stroke="#fff" stroke-width="3"/><path d="M33 60l12 12 24-26" stroke="#fff" stroke-width="7" stroke-linecap="square"/></svg></div>';
    }
    if (kind === 'lantern') {   /* LANTERN без текста — для тех, у кого нет русского */
      return '<div class="art art-lantern"><div class="glow"></div><svg viewBox="0 0 80 120" fill="none"><path d="M28 6h24M40 6v8M22 14h36l-4 10H26Z" stroke="#fff" stroke-width="4"/><rect x="20" y="24" width="40" height="70" rx="4" stroke="#fff" stroke-width="4" fill="#0d0d0d"/><path d="M40 40c9 12 10 22 0 36-10-14-9-24 0-36Z" fill="#ffd27a"/><path d="M40 54c4 6 4 11 0 18-4-7-4-12 0-18Z" fill="#fff6dd"/><path d="M16 94h48v8H16Z" fill="#fff"/></svg></div>';
    }
    if (kind === 'boost') {
      return '<div class="art art-boost"><div class="fps"><span>FPS</span><b>57</b><s>24</s></div><div class="tr">' + (BOOST_TO[lang] ? '"New Game" → "' + BOOST_TO[lang] + '"' : '"Nouvelle partie" → "New Game"') + '</div></div>';
    }
    return '';
  }
  const media = (p, lazy) => (keyOf(p) ? '<img src="' + keyOf(p) + '" alt="' + esc(T(p.name)) + '" decoding="async"' + (lazy ? ' loading="lazy"' : '') + '>' : art(p.art));
  const status = (p) => '<span class="tag' + (p.ugc ? ' ugc' : '') + '"><i class="blink"></i>' + esc(t(p.status)) + '</span>' + (p.age18 ? '<span class="tag age">18+</span>' : p.age16 ? '<span class="tag age">16+</span>' : '') + (p.price ? '<span class="tag price">⭐ ' + p.price + '</span>' : '');
  const btns = (p) => (p.links || []).map((l, i) =>
    '<a class="btn ' + (i === 0 ? 'btn-w' : 'btn-o') + '" href="' + esc(l.url) + '"' + (l.url.indexOf('http') === 0 ? ' target="_blank" rel="noopener' + (p.ugc ? ' nofollow ugc' : '') + '"' : '') +
    (l.dl ? ' download' : '') + (p.id ? ' data-own="' + p.id + '"' : '') + '>' + (l.dl ? DL : GO) + esc(T(l.t)) + (l.size ? ' <small>' + l.size + '</small>' : '') + '</a>').join('');

  /* ---------- витрина ---------- */
  function renderHero() {
    // 16 дек (владелец: «самое главное — нашу игру показывать на главном»): сверху крупно только главная игра
    FEAT = PROJECTS.filter((p) => p.main); if (!FEAT.length) FEAT = PROJECTS.filter((p) => p.featured && p.cat !== 'mods' && speaks(p)); if (!FEAT.length) FEAT = PROJECTS.filter((p) => p.featured);
    if (slide >= FEAT.length) slide = 0;
    $('#slides').innerHTML = FEAT.map((p, i) =>
      '<div class="slide' + (i === slide ? ' on' : '') + '">' +
        '<div class="shot" data-open="' + p.id + '">' + media(p) + '<span class="rec">' + pad2(i + 1) + ' / ' + pad2(FEAT.length) + '</span></div>' +
        '<div class="slide-in">' +
          '<div class="tags"><span class="tag solid">' + esc(T(p.type)) + '</span>' + status(p) + (p.age ? '<span class="tag">' + p.age + '</span>' : '') + '</div>' +
          '<h1' + nl(p) + '>' + esc(T(p.name)) + '</h1>' +
          '<p class="hook">' + esc(T(p.hook)) + '</p>' +
          '<div class="cta">' + btns({ id: p.id, links: (p.links || []).slice(0, 1) }) + '<button class="btn btn-o" data-open="' + p.id + '">' + t('more') + '</button></div>' +
        '</div></div>').join('');
    $('#thumbs').innerHTML = FEAT.map((p, i) =>
      '<button class="thumb' + (i === slide ? ' on' : '') + '" data-slide="' + i + '"><div class="tmini">' + (keyOf(p) ? '<img src="' + keyOf(p) + '" alt="">' : '<div class="art art-' + p.art + '"></div>') + '</div>' +
      '<div><b' + nl(p) + '>' + esc(T(p.name)) + '</b><span>' + esc(T(p.type)).split(' · ')[0] + '</span></div><i class="bar"></i></button>').join('');
    $('#thumbs').hidden = FEAT.length < 2; $('#hero').classList.toggle('solo', FEAT.length < 2);
    if (FEAT.length > 1) schedule(); else clearTimeout(timer);
  }
  function schedule() { clearTimeout(timer); if (FEAT.length > 1) timer = setTimeout(() => go(slide + 1), 7000); }
  function setSlide(i) {
    slide = (i + FEAT.length) % FEAT.length;
    document.querySelectorAll('.slide').forEach((s, k) => s.classList.toggle('on', k === slide));
    document.querySelectorAll('.thumb').forEach((s, k) => { s.classList.remove('on'); void s.offsetWidth; s.classList.toggle('on', k === slide); });
  }
  /* смена слайда: экран закрывается пикселями, слайд меняется, пиксели рассыпаются */
  let wiping = false;
  function go(i) {
    schedule();
    if (wiping) return;
    if (REDUCED || document.hidden) { setSlide(i); return; }
    wiping = true;
    pixelWipe($('#wipe'), () => setSlide(i), () => { wiping = false; });
  }
  function pixelWipe(cv, mid, done) {
    const r = cv.getBoundingClientRect();
    const cell = Math.max(22, Math.round(Math.min(r.width, r.height) / 20));
    const cw = Math.ceil(r.width / cell), ch = Math.ceil(r.height / cell);
    cv.width = cw; cv.height = ch;
    cv.style.imageRendering = 'pixelated';
    const ctx = cv.getContext('2d');
    const delay = [];   // у каждой клетки своё время: волна по диагонали + немного случайности
    for (let y = 0; y < ch; y++) for (let x = 0; x < cw; x++) delay.push((x / cw) * 0.55 + (y / ch) * 0.15 + Math.random() * 0.3);
    const shade = delay.map((d, k) => 6 + ((k * 37) % 5) * 5);
    const DUR = 1300, CELL = 0.22;   // вся смена и длительность затухания одной клетки (доля)
    const ease = (x) => (x <= 0 ? 0 : x >= 1 ? 1 : x * x * (3 - 2 * x));
    let t0 = null, swapped = false;
    function frame(ts) {
      if (t0 === null) t0 = ts;
      const e = Math.min(1, (ts - t0) / DUR);
      ctx.clearRect(0, 0, cw, ch);
      if (!swapped && e >= 0.5) { swapped = true; mid(); }
      for (let k = 0; k < delay.length; k++) {
        const d = delay[k] / 1.0 * 0.5 * (1 - CELL * 2) / 0.5;      // начало закрытия клетки в первой половине
        const a1 = ease((e - d * 0.5) / CELL);                     // закрывается
        const a2 = ease((e - 0.5 - d * 0.5) / CELL);               // открывается
        const a = Math.max(0, a1 - a2);
        if (a <= 0.01) continue;
        const g = shade[k];
        ctx.fillStyle = 'rgba(' + g + ',' + g + ',' + g + ',' + a.toFixed(3) + ')';
        ctx.fillRect(k % cw, Math.floor(k / cw), 1, 1);
      }
      if (e < 1) requestAnimationFrame(frame);
      else { ctx.clearRect(0, 0, cw, ch); done(); }
    }
    requestAnimationFrame(frame);
  }

  /* ---------- библиотека ---------- */
  // моды — с выбором игры (пока одна — Minecraft) и карточкой «Сделал свой мод? Отправь»
  let game = 'all';
  const GAMES = () => [...new Set(PROJECTS.filter((p) => p.game).map((p) => p.game))];
  // 17 дек (владелец: «Майнкрафт убери с главной! Только модификации»): моды на главной («Все», «В браузере») не показываем —
  // только во вкладке «Моды» и в Мастерской; поиском найти можно
  const isMod = (p) => p.cat === 'mods';
  const inCat = (p) => (cat === 'all' ? (!isMod(p) || !!query) : cat === 'web' ? p.web && !isMod(p) : p.cat === cat) && (cat !== 'mods' || game === 'all' || p.game === game);
  // поиск: все слова запроса — в названии, типе, слогане или игре (на языке гостя и на английском)
  let query = '';
  const hay = (p) => [T(p.name), T(p.type), T(p.hook), p.game || '', typeof p.name === 'object' ? p.name.en + ' ' + p.name.ru : '', p.type && p.type.en].join(' ').toLowerCase();
  const match = (p) => !query || query.split(/\s+/).every((w) => hay(p).indexOf(w) >= 0);
  /* 5 дек (владелец: «игра, которая не поддерживает язык какой-то страны, просто не будет показываться»): фильтр по языку сайта.
     Языки проекта — ll (data.js) или языки, которые отметил автор. СНГ (кроме украинского) и Молдова принимают русский; all/none — для всех.
     «Показать остальные» — только до перезагрузки страницы (не запоминается). */
  const RU_OK = ['kk', 'be', 'ky', 'uz', 'tg', 'tk', 'hy', 'az', 'ro'];
  let allLangs = false;
  const speaks = (p) => { const l = p.ll; if (!Array.isArray(l) || !l.length) return true;
    return l.indexOf('all') >= 0 || l.indexOf('none') >= 0 || l.indexOf(lang) >= 0 || (RU_OK.indexOf(lang) >= 0 && l.indexOf('ru') >= 0); };
  /* 16 дек (владелец: «чтоб на главном можно было сортировать»): фильтр по платформе и языку, сортировка */
  let fPlat = '', fLang = '', fSort = 'pop';
  const platsOf = (p) => (Array.isArray(p.pl) ? p.pl : p.ugc && Array.isArray(p._plat) ? p._plat : []);
  const platOk = (p) => !fPlat || platsOf(p).indexOf(fPlat) >= 0;
  const langOk = (p) => (fLang === 'all' ? true : fLang ? (!Array.isArray(p.ll) || !p.ll.length || p.ll.indexOf('all') >= 0 || p.ll.indexOf('none') >= 0 || p.ll.indexOf(fLang) >= 0) : allLangs || speaks(p));
  const dateOf = (p) => p.ts || Math.max(0, ...NEWS_L.filter((n) => n.id === p.id).map((n) => Date.parse(n.d) || 0));
  const sorted = (list) => (fSort === 'new' ? list.slice().sort((a, b) => dateOf(b) - dateOf(a)) : fSort === 'name' ? list.slice().sort((a, b) => String(T(a.name)).localeCompare(String(T(b.name)), lang)) : list);
  const PL_ALL = ['web', 'android', 'ios', 'windows', 'mac', 'linux', 'telegram', 'minecraft'];
  const plName = (x) => (x === 'web' ? t('pl_web') : x === 'telegram' ? 'Telegram' : PLAT_N[x] || x);
  function renderFilters() {
    const el = $('#filters'); if (!el) return;
    const plats = PL_ALL.filter((x) => PROJECTS.some((p) => !p.preview && (cat === 'mods' || !isMod(p)) && platsOf(p).indexOf(x) >= 0));
    const langs = Object.keys(LANG_N).filter((c) => PROJECTS.some((p) => !p.preview && Array.isArray(p.ll) && p.ll.indexOf(c) >= 0));
    const sel = (id, lab, v, opts) => '<label class="fsel"><span class="sr">' + esc(lab) + '</span><select id="' + id + '" aria-label="' + esc(lab) + '">' + opts.map((o) => '<option value="' + o[0] + '"' + (o[0] === v ? ' selected' : '') + '>' + esc(o[1]) + '</option>').join('') + '</select></label>';
    el.innerHTML = sel('fplat', t('f_plat_l'), fPlat, [['', t('f_plat_any')]].concat(plats.map((x) => [x, plName(x)]))) +
      sel('flang', t('f_lang_l'), fLang, [['', t('f_lang_mine')], ['all', t('f_lang_all')]].concat(langs.map((c) => [c, LANG_N[c]]))) +
      sel('fsort', t('f_sort_l'), fSort, [['pop', t('f_sort_pop')], ['new', t('f_sort_new')], ['name', t('f_sort_name')]]);
  }
  // в карточке: на каких платформах и на каких языках
  const tileMeta = (p) => { const pl = platsOf(p), l = Array.isArray(p.ll) ? p.ll : null;
    const lt = !l || !l.length ? '' : l.indexOf('all') >= 0 || l.indexOf('none') >= 0 ? t('f_lang_any') : l.length > 4 ? t('langs_n').replace('%n', l.length) : l.map((c) => (L_SHORT[c] || c.toUpperCase())).join(' · ');
    return pl.length || lt ? '<div class="tile-meta">' + pl.map((x) => '<span class="pl">' + esc(plName(x)) + '</span>').join('') + (lt ? '<span class="ln" title="' + esc(l.filter((c) => LANG_N[c]).map((c) => LANG_N[c]).join(', ')) + '">🌐 ' + esc(lt) + '</span>' : '') + '</div>' : ''; };
  const shown = (p) => !p.preview && langOk(p) && platOk(p) && inCat(p) && match(p);
  function langLine() {
    const el = $('#langhide'); if (!el) return;
    const n = fLang ? 0 : PROJECTS.filter((p) => !p.preview && inCat(p) && platOk(p) && match(p) && !speaks(p)).length;
    el.hidden = !n;
    if (n) el.innerHTML = '<span>' + esc(t(allLangs ? 'lf_all' : 'lf_hid').replace('%n', n)) + '</span><button type="button" class="linkbtn" data-alllangs>' + esc(t(allLangs ? 'lf_hide' : 'lf_show')) + '</button>';
  }
  function renderPromo() {
    const el = $('#promo'); if (!el) return;
    const list = PROJECTS.filter((p) => p.promo && !p.preview && !isMod(p) && speaks(p));
    el.hidden = !list.length || !!query || cat !== 'all';
    el.innerHTML = list.length ? '<div class="promo-h"><span class="kicker">' + esc(t('promo_t')) + '</span><span class="tag adtag">' + esc(t('promo_ad')) + '</span></div><div class="grid promo-grid">' + list.slice(0, 6).map((p) => tile(p).replace(' reveal', ' in')).join('') + '</div>' : '';
  }
  const NEWS_L = typeof NEWS !== 'undefined' ? NEWS : [];
  const isUpd = (id) => NEWS_L.some((n) => n.id === id && (Date.now() - Date.parse(n.d)) / 864e5 < 14);
  const HEART = '<svg viewBox="0 0 11 10" shape-rendering="crispEdges"><path d="M1 1h3v1h1v1h1V2h1V1h3v1h1v3h-1v1H9v1H8v1H7v1H4V8H3V7H2V6H1V5H0V2h1z"/></svg>';
  const heart = (id) => '<button class="heart' + (wished(id) ? ' on' : '') + '" data-wish="' + id + '" aria-pressed="' + wished(id) + '" title="' + esc(t(wished(id) ? 'wish_on' : 'wish_add')) + '" aria-label="' + esc(t(wished(id) ? 'wish_on' : 'wish_add')) + '">' + HEART + '</button>';
  const tile = (p, hide) =>
      '<article class="tile reveal' + (hide ? ' hide' : '') + (p.age18 && !adultOk() ? ' adult' : '') + '" data-open="' + p.id + '" data-cat="' + p.cat + '" data-g="' + esc(p.game || '') + '" tabindex="0">' +
        '<div class="tile-media">' + media(p, true) + '<div class="tags">' + status(p) + (isUpd(p.id) ? '<span class="tag upd">' + esc(t('upd')) + '</span>' : '') + '</div>' + heart(p.id) + '</div>' +
        '<div class="tile-body"><div class="tile-type">' + esc(T(p.type)) + '</div><h3' + nl(p) + '>' + esc(T(p.name)) + '</h3><p>' + esc(T(p.hook)) + '</p>' + tileMeta(p) +
        '<div class="tile-foot"><span>' + (p.version ? t('version') + ' <b>' + esc(p.version) + '</b> ' : '') + '<span class="sc" data-sc="' + p.id + '"></span></span><span class="go">' + t('more') + ' →</span></div></div>' +
      '</article>';
  const subTile = (hide) => '<article class="tile submit reveal' + (hide ? ' hide' : '') + '" data-submit tabindex="0"><div class="tile-body"><div class="tile-type">' + esc(t('pb_tile_k')) + '</div><h3>' + esc(t('pb_tile_t')) + '</h3><p>' + esc(t('pb_tile_d')) + '</p>' +
      '<div class="tile-foot"><span></span><span class="go">' + esc(t('pb_btn')) + ' →</span></div></div></article>';
  const subShown = () => !query && cat !== 'web';
  function renderGames() { const g = $('#gchips'); if (!g) return; g.hidden = cat !== 'mods';
    g.innerHTML = ['all'].concat(GAMES()).map((x) => '<button class="' + (x === game ? 'on' : '') + '" data-game="' + esc(x) + '">' + (x === 'all' ? t('mods_all') : esc(x)) + '</button>').join(''); }
  function renderGrid() {
    $('#chips').innerHTML = CATS.map((c) => '<button class="' + (c === cat ? 'on' : '') + '" data-cat="' + c + '">' + t('cat_' + c) + '</button>').join('');
    renderGames(); renderFilters();
    $('#grid').innerHTML = sorted(PROJECTS).map((p) => tile(p, !shown(p))).join('') + subTile(!subShown());
    nothingMsg(); langLine(); renderPromo();
  }
  function nothingMsg() { const n = $('#nothing'); if (n) n.hidden = PROJECTS.some(shown) || subShown(); }
  function applyFilter() {
    $('#chips').querySelectorAll('button').forEach((b) => b.classList.toggle('on', b.dataset.cat === cat)); renderGames();
    $('#grid').querySelectorAll('.tile').forEach((el) => {
      const show = el.hasAttribute('data-submit') ? subShown() : shown(P(el.dataset.open));
      const was = !el.classList.contains('hide');
      el.classList.toggle('hide', !show);
      if (show && !was) { el.classList.remove('in'); void el.offsetWidth; el.style.animationDelay = '0s'; el.classList.add('in'); }
    });
    nothingMsg(); langLine(); renderPromo();
  }
  /* 16 дек (владелец: «дать понять, что наш сервис умеет много чего, чего нет у других»): блок «Друзья» на главной.
     Только то, что правда работает: шифр сообщений на устройстве, Gabbo без ника и IP, звонки (тест). */
  function renderEco() {
    const el = $('#eco'); if (!el) return;
    const card = (ic, k) => { const tag = k === 'stray' ? 'a class="eco-c eco-link pxc" href="#gabbo"' : 'div class="eco-c pxc"';
      return '<' + tag + '><div class="eco-ic" aria-hidden="true">' + ic + '</div><h3>' + esc(t('eco_' + k)) + '</h3><p>' + esc(t('eco_' + k + '_d')) + '</p></' + tag.split(' ')[0] + '>'; };
    el.innerHTML = '<div class="block-head reveal in"><div><span class="kicker">' + esc(t('eco_k')) + '</span><h2>' + esc(t('eco_t')) + '</h2><p class="eco-lead">' + esc(t('eco_lead')) + '</p></div>' +
      '<a class="btn btn-w" href="#social">' + esc(t('eco_go')) + ' →</a></div>' +
      '<div class="eco-grid">' + card('✉', 'msg') + card('🎧', 'stray') + card('📞', 'call') + card('🙈', 'anon') + '</div>';
  }
  document.addEventListener('change', (e) => {
    const id = e.target && e.target.id; if (id !== 'fplat' && id !== 'flang' && id !== 'fsort') return;
    if (id === 'fplat') fPlat = e.target.value; if (id === 'flang') fLang = e.target.value; if (id === 'fsort') fSort = e.target.value;
    if (id === 'fsort') renderGrid(); else applyFilter();
  });
  const SUB_API = 'https://office-dreams-production.up.railway.app/api/studio/mod-submit';
  function openSubmit() {
    const card = $('#sheetcard'), f = (k, type, req) => '<label class="sf"><span>' + esc(t(k)) + (req ? ' *' : '') + '</span>' + (type === 'area' ? '<textarea name="' + k.slice(2) + '" rows="3" maxlength="1500"></textarea>' : '<input name="' + k.slice(2) + '" maxlength="300"' + (req ? ' required' : '') + (k === 'f_game' ? ' value="Minecraft"' : '') + '>') + '</label>';
    card.innerHTML = '<button class="sheet-x" data-close aria-label="' + t('close') + '">×</button><div class="sheet-body subform"><div class="tile-type">' + t('cat_mods') + '</div><h2>' + esc(t('sub_title')) + '</h2><p>' + esc(t('sub_d')) + '</p>' +
      '<form id="subf">' + f('f_mod', 'in', 1) + f('f_game', 'in') + f('f_link', 'in', 1) + f('f_about', 'area') + f('f_name', 'in') + f('f_contact', 'in', 1) +
      '<input name="hp" tabindex="-1" autocomplete="off" style="position:absolute;left:-5000px" aria-hidden="true"><button class="btn sub-go" type="submit">' + esc(t('f_send')) + '</button><p class="sub-msg" id="submsg"></p></form></div>';
    $('#sheet').hidden = false; document.body.classList.add('lock');
    $('#subf').onsubmit = async (e) => { e.preventDefault(); const fd = Object.fromEntries(new FormData(e.target)); fd.lang = lang; const b = e.target.querySelector('.sub-go'); b.disabled = true;
      try { const r = await fetch(SUB_API, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(fd) }); const j = await r.json().catch(() => ({}));
        if (!r.ok || !j.ok) throw new Error(); $('#submsg').textContent = t('f_ok'); e.target.reset(); me.f.modder = 1; gain(20); thanks(innerWidth / 2, innerHeight / 2); }
      catch (err) { $('#submsg').textContent = t('f_err'); b.disabled = false; } };
  }

  /* ---------- 6 дек: игры авторов (владелец: «как люди будут выкладывать свои игры… как в Стиме, только по-своему») ----------
     Автор заполняет страницу на #publish, картинки грузятся на наш сервер, файлы игры — ссылками на его страницы.
     После проверки владельцем (/gameok в боте) игра появляется в магазине с меткой «Сообщество»: отзывы, желаемое, статистика.
     Сервер — server/sitegames.js в office-dreams. */
  const GENRES = ['horror', 'action', 'adventure', 'puzzle', 'rpg', 'strategy', 'sim', 'casual', 'arcade', 'story', 'multi', 'other'];
  const PLATS = ['web', 'android', 'ios', 'windows', 'mac', 'linux', 'minecraft'];
  const PLAT_N = { android: 'Android', ios: 'iPhone', windows: 'Windows', mac: 'macOS', linux: 'Linux', minecraft: 'Minecraft' };
  const LINKK = ['itch', 'gp', 'appstore', 'steam', 'github', 'dl', 'site'];
  const LINK_N = { itch: 'itch.io', gp: 'Google Play', appstore: 'App Store', steam: 'Steam', github: 'GitHub' };
  const linkName = (k) => LINK_N[k] || t('pb_l_' + k);
  // языки игры — как называют себя сами (без перевода), none — «без текста»
  const LANG_N = { ru: 'Русский', uk: 'Українська', en: 'English', kk: 'Қазақша', be: 'Беларуская', ky: 'Кыргызча', uz: 'Oʻzbekcha', tg: 'Тоҷикӣ', tk: 'Türkmençe', hy: 'Հայերեն', az: 'Azərbaycanca', ro: 'Română',
    de: 'Deutsch', es: 'Español', fr: 'Français', it: 'Italiano', pt: 'Português', pl: 'Polski', tr: 'Türkçe', zh: '中文', ja: '日本語', ko: '한국어' };
  const GLANGS = Object.keys(LANG_N).concat(['none']);
  const langNames = (a) => (Array.isArray(a) ? a.map((x) => (x === 'none' ? t('pb_nolang') : LANG_N[x] || x)).join(', ') : String(a || ''));
  const unlocked = {};   // ссылки платных игр, которые этот человек купил (или это его игры)
  const imgUrl = (id) => (id ? (SUPPORT.api || '') + 'img/' + id : '');
  let UGC = [];
  try { const c = JSON.parse(localStorage.getItem('yg_ugc') || 'null'); if (Array.isArray(c)) UGC = c; } catch (e) {}
  function ugcP(g) {
    const links = [], u = g.locked ? unlocked[g.id] : null, play = u ? u.play : g.play;
    if (play) links.push({ t: t('pb_play'), url: play });
    ((u ? u.links : g.links) || []).forEach((l) => { if (l.url) links.push({ t: (l.k === 'dl' || l.k === 'site' ? '' : t('pb_get') + ' · ') + linkName(l.k), url: l.url }); });
    if (g.video) links.push({ t: t('pb_trailer'), url: g.video });
    return { id: g.id, ugc: true, preview: !!g.preview, cat: g.kind || 'games', game: g.kind === 'mods' ? g.forGame || undefined : undefined, web: !!g.play, accent: '#9fe870',
      name: g.title || '…', version: g.version || '', status: 'st_ugc', age16: !!g.age16, age18: !!g.age18, key: imgUrl(g.cover), shots: [g.cover].concat(g.shots || []).filter(Boolean).map(imgUrl),
      type: (g.genres && g.genres.length ? g.genres.map((x) => t('g_' + x)).join(' · ') : t('cat_' + (g.kind || 'games'))), hook: g.short || '', about: g.about || '',
      features: g.feats || [], platforms: (g.plat || []).map((x) => PLAT_N[x] || t('pb_pl_web')).join(' · ') || '—', _plat: (g.plat || []).filter((x) => PLATS.indexOf(x) >= 0), how: g.how || '', links,
      dev: g.dev || 'Indie', devSeed: g.devSeed || '', langsTxt: langNames(g.langs), ll: Array.isArray(g.langs) ? g.langs : null, ts: g.ts,
      price: g.price || 0, locked: !!g.locked && !u, owned: !!u, promo: !!g.promo };
  }
  function applyUgc() {
    for (let i = PROJECTS.length - 1; i >= 0; i--) if (PROJECTS[i].ugc) PROJECTS.splice(i, 1);
    UGC.forEach((g) => { if (g && /^u-[a-z0-9]{8}$/.test(g.id)) PROJECTS.push(ugcP(g)); });
  }
  async function loadUgc() {
    if (!API) return;
    try {
      const j = await api('games');
      if (!j.ok || !Array.isArray(j.games)) return;
      const keep = UGC.filter((g) => g.preview);
      UGC = j.games.concat(keep);
      try { localStorage.setItem('yg_ugc', JSON.stringify(j.games)); } catch (e) {}
      applyUgc(); renderGrid(); renderWs(); renderLib(); paintScores(); observe();
      const h = location.hash.slice(1);
      if (/^u-/.test(h) && P(h) && $('#sheet').hidden) openSheet(h, false);
    } catch (e) { /* нет связи — показываем то, что было в прошлый раз */ }
  }
  // предпросмотр черновика по ссылке из бота (?pv=…#u-xxxx) — для владельца и автора
  async function loadPreview() {
    const pv = new URLSearchParams(location.search).get('pv'), id = location.hash.slice(1);
    if (!pv || !/^u-[a-z0-9]{8}$/.test(id) || !API) return;
    try {
      const j = await api('game/' + id + '?pv=' + encodeURIComponent(pv));
      if (!j.ok) return;
      UGC = UGC.filter((g) => g.id !== id).concat([j.game]); applyUgc(); openSheet(id, false);
    } catch (e) {}
  }

  // страница «Выложить игру»
  let pb = { list: null, edit: null, msg: '', busy: false, dev: null, can: false, tab: 'home', devForm: false, devMsg: '' };
  const STATE_C = { draft: '', pending: 'wait', live: 'ok', rejected: 'bad', hidden: 'bad' };
  async function loadMine() {
    if (!acct) { pb.list = []; return renderPublish(); }
    try { const j = await api('mygames'); if (j.ok) { pb.list = j.games; pb.money = j.money || null; pb.dev = j.dev || null; pb.can = !!j.can; if (j.games.some((g) => g.live) && !me.f.dev) { me.f.dev = 1; gain(40); } } else pb.list = pb.list || []; }
    catch (e) { pb.msg = t('rev_err'); pb.list = pb.list || []; }
    if (pb.want && pb.dev) { const k = pb.want; pb.want = null; return editGame(null, k); }
    if (pb.want && !pb.dev) pb.devMsg = t('dv_need_dev');
    renderPublish();
  }
  async function saveDev() {
    const f = $('#dvform'); if (!f || pb.busy) return;
    const d = { name: f.elements.name.value.trim(), about: f.elements.about.value, site: f.elements.site.value.trim() }, first = !pb.dev;
    if (d.name.length < 2) { pb.devMsg = t('dv_e_name'); renderPublish(); return; }
    pb.busy = true; pb.devMsg = ''; renderPublish();
    let j = null;
    try { await ensureAcct(); j = await api('dev', 'POST', d); } catch (e) { j = null; }
    pb.busy = false;
    if (!j || !j.ok) {
      if (j && j.err === 'login') pb.can = false;
      pb.devMsg = t(!j ? 'rev_err' : j._st === 429 ? 'lg_e_slow' : { login: 'dv_login_d', name: 'dv_e_name', ours: 'dv_e_ours' }[j.err] || 'rev_err');
      renderPublish(); const m = $('#dvmsg'); if (m && m.textContent) { m.textContent = pb.devMsg; }
      // поля формы не теряем: вписываем введённое обратно
      const f2 = $('#dvform'); if (f2) { f2.elements.name.value = d.name; f2.elements.about.value = d.about; f2.elements.site.value = d.site; }
      return;
    }
    pb.dev = j.dev; pb.can = true; pb.devForm = false; pb.devMsg = '';
    if (first) note('✓ ' + t('dv_welcome'));
    if (pb.want) { const k = pb.want; pb.want = null; return editGame(null, k); }
    renderPublish(); scrollTo({ top: 0, behavior: REDUCED ? 'auto' : 'smooth' });
  }
  const empty = () => ({ title: '', kind: 'games', forGame: '', genres: [], short: '', about: '', feats: [], how: '', plat: [], play: '', links: [{ k: 'itch', url: '' }], langs: [LANG_N[lang] ? lang : 'en'], price: 0, version: '', cover: '', shots: [], video: '', age16: false, dev: me.nick || '', contact: '', agree: false });
  function editGame(id, kind) {
    if (!id && !pb.dev) {   // сначала профиль разработчика; форма откроется сама, когда он появится
      pb.want = kind || 'games';
      if (pb.list !== null) { pb.devMsg = t('dv_need_dev'); renderPublish(); const x = $('.dv-steps'); if (x) x.scrollIntoView({ behavior: REDUCED ? 'auto' : 'smooth', block: 'start' }); }
      return;
    }
    const row = id && pb.list && pb.list.filter((g) => g.id === id)[0];
    const g = Object.assign(empty(), row ? row.draft : {}, kind && !row ? { kind } : {});
    if (!g.links.length) g.links = [{ k: 'itch', url: '' }];
    if (!Array.isArray(g.langs)) g.langs = [];   // старые игры: языки были строкой — выбрать заново
    pb.edit = { id: row ? row.id : null, g, row }; pb.msg = '';
    renderPublish();
    const e = $('#pbform'); if (e) e.scrollIntoView({ behavior: REDUCED ? 'auto' : 'smooth', block: 'start' });
  }
  const fld = (k, inner, req, hint) => '<label class="pf" data-f="' + k + '"><span>' + esc(t('pb_f_' + k)) + (req ? ' *' : '') + '</span>' + inner + (hint ? '<small>' + esc(hint) + '</small>' : '') + '</label>';
  /* 5 дек (владелец: «есть просто человек, а есть разработчик… свои инструменты»): раздел «Авторам».
     Не разработчик — объяснение, 3 шага и кнопка «Стать разработчиком» (только со входом).
     Разработчик — кабинет: Обзор · Игры · Моды · Заработок · Правила, кнопки «Новая игра» и «Новый мод». */
  const canDev = () => !!(pb.can || wal.tg || wal.mail || wal.google);
  const pbRow = (r) => { const d = r.draft || {}, st = r.state === 'live' && r.live ? 'live' : r.state;
        return '<div class="pb-row"><div class="pb-th">' + (d.cover ? '<img src="' + esc(imgUrl(d.cover)) + '" alt="" loading="lazy">' : '<span class="mark">?</span>') + '</div>' +
          '<div class="pb-info"><b>' + esc(d.title || '…') + '</b><span class="pb-st ' + (STATE_C[st] || '') + '">' + esc(t('pb_st_' + st)) + '</span>' + (r.live && st !== 'live' ? ' <span class="pb-st ok">' + esc(t('pb_st_live')) + '</span>' : '') +
          (d.kind === 'mods' && d.forGame ? '<span class="pb-for">' + esc(d.forGame) + '</span>' : '') +
          (r.state === 'rejected' && r.note ? '<p class="pb-note">' + esc(t('pb_note')) + ': ' + esc(r.note) + '</p>' : '') +
          (r.state === 'pending' ? '<p class="pb-note">' + esc(t('pb_wait_owner')) + '</p>' : '') +
          (r.stats ? '<p class="pb-stats">👁 ' + r.stats.views + ' · ♥ ' + r.stats.wish + ' · 👍 ' + r.stats.up + ' · 👎 ' + r.stats.down + (r.stats.sales ? ' · 🛒 ' + r.stats.sales + ' · ⭐ ' + r.stats.earned : '') + '</p>' : '') +
          (r.promo ? '<p class="pb-promo">📣 ' + esc(t('pb_promo_on').replace('%d', fmtDate(new Date(r.promo).toISOString().slice(0, 10)))) + '</p>' : '') + '</div>' +
          '<div class="pb-acts"><button class="btn btn-o" type="button" data-pbedit="' + r.id + '">' + esc(t('pb_edit')) + '</button>' + (r.live ? '<a class="btn btn-o" href="#' + r.id + '">' + esc(t('pb_open')) + '</a>' +
          '<button class="btn btn-o pb-pro" type="button" data-pbpromo="' + r.id + '">📣 ' + esc(t(r.promo ? 'pb_promo_more' : 'pb_promo')) + ' · ⭐ 300</button>' : '') + '</div></div>'; };
  function devFormHtml() {
    const d = pb.dev || {};
    return '<form class="dv-form" id="dvform" novalidate><h3>' + esc(t('dv_form_t')) + '</h3>' +
      '<label class="pf"><span>' + esc(t('dv_name')) + ' *</span><input name="name" maxlength="40" autocomplete="nickname" value="' + esc(d.name || me.nick || '') + '"></label>' +
      '<label class="pf"><span>' + esc(t('dv_about')) + '</span><textarea name="about" rows="3" maxlength="400">' + esc(d.about || '') + '</textarea></label>' +
      '<label class="pf"><span>' + esc(t('dv_site')) + '</span><input name="site" type="url" inputmode="url" maxlength="400" placeholder="https://…" value="' + esc(d.site || '') + '"></label>' +
      '<p class="pb-msg" id="dvmsg" role="status">' + esc(pb.devMsg) + '</p>' +
      '<div class="pb-go"><button class="btn btn-w" type="button" data-dvsave' + (pb.busy ? ' disabled' : '') + '>' + esc(t(pb.dev ? 'dv_save' : 'dv_become')) + '</button>' + (pb.dev ? '<button class="btn btn-o" type="button" data-dvcancel>' + esc(t('close')) + '</button>' : '') + '</div></form>';
  }
  function devIntro() {
    return '<div class="dv-who"><div class="dv-card"><h3>🎮 ' + esc(t('dv_pl_t')) + '</h3><p>' + esc(t('dv_pl_d')) + '</p><a class="btn btn-o" href="#projects">' + esc(t('dv_pl_go')) + '</a></div>' +
      '<div class="dv-card dv-main"><h3>🛠 ' + esc(t('dv_dv_t')) + '</h3><p>' + esc(t('dv_dv_d')) + '</p></div></div>' +
      '<div class="dv-steps pxc"><h3>' + esc(t('dv_steps_t')) + '</h3><ol>' + ['dv_s1', 'dv_s2', 'dv_s3'].map((k, i) => '<li class="' + (i === 0 && canDev() ? 'done' : '') + '"><b>' + (i + 1) + '</b><span>' + esc(t(k)) + '</span></li>').join('') + '</ol>' +
      (canDev() ? devFormHtml() : '<div class="dv-login"><p>' + (pb.devMsg ? '<b>' + esc(pb.devMsg) + '</b> ' : '') + esc(t('dv_login_d')) + '</p><button class="btn btn-w" type="button" data-login>' + esc(t('lg_in')) + '</button></div>') + '</div>' +
      '<div class="pb-top pxc"><div><p class="pb-lead">' + esc(t('pb_lead')) + '</p><ul class="pb-perks">' + ['pb_p1', 'pb_p2', 'pb_p3', 'pb_p4', 'pb_p5'].map((k) => '<li>' + esc(t(k)) + '</li>').join('') + '</ul></div>' +
      '<div class="pb-rules"><b>' + esc(t('pb_rules_t')) + '</b><p>' + esc(t('pb_rules')) + '</p></div></div>';
  }
  function devTab() {
    const L = pb.list || [], tab = pb.tab;
    if (pb.list === null) return '<p class="pass-hint">' + esc(t('rev_load')) + '</p>';
    if (tab === 'games' || tab === 'mods') {
      const rows = L.filter((r) => ((r.draft || {}).kind === 'mods') === (tab === 'mods'));
      return (rows.length ? '<div class="pb-mine">' + rows.map(pbRow).join('') + '</div>' : '<p class="lib-empty">' + esc(t(tab === 'mods' ? 'dv_none_mods' : 'pb_none')) + '</p>') +
        '<button class="btn btn-w pb-newbtn" type="button" data-pbnew="' + tab + '">+ ' + esc(t(tab === 'mods' ? 'dv_new_mod' : 'dv_new_game')) + '</button>';
    }
    if (tab === 'money') return moneyBox(true) + '<p class="pass-hint">' + esc(t('pb_h_price')) + '</p>';
    if (tab === 'rules') return '<div class="pb-top"><div><ul class="pb-perks">' + ['pb_p1', 'pb_p2', 'pb_p3', 'pb_p4', 'pb_p5'].map((k) => '<li>' + esc(t(k)) + '</li>').join('') + '</ul>' +
      '<h4>' + esc(t('dv_check_t')) + '</h4><p class="pass-hint">' + esc(t('dv_check_d')) + '</p></div><div class="pb-rules"><b>' + esc(t('pb_rules_t')) + '</b><p>' + esc(t('pb_rules')) + '</p></div></div>';
    const sum = (k) => L.reduce((n, r) => n + ((r.stats || {})[k] || 0), 0);
    const kpi = [['dv_k_live', L.filter((r) => r.live).length + ' / ' + L.length], ['dv_k_views', sum('views')], ['dv_k_wish', sum('wish')], ['dv_k_sales', sum('sales')], ['dv_k_earned', '⭐ ' + ((pb.money || {}).earned || 0)]];
    const wait = L.filter((r) => r.state === 'pending' || r.state === 'rejected');
    return '<div class="dv-kpi">' + kpi.map((x) => '<div><small>' + esc(t(x[0])) + '</small><b>' + esc(String(x[1])) + '</b></div>').join('') + '</div>' +
      (wait.length ? '<div class="pb-mine">' + wait.map(pbRow).join('') + '</div>' : '') +
      '<div class="dv-tips"><h4>' + esc(t('dv_tips_t')) + '</h4><ul>' + ['dv_tip1', 'dv_tip2', 'dv_tip3'].map((k) => '<li>' + esc(t(k)) + '</li>').join('') + '</ul></div>';
  }
  function renderPublish() {
    const el = $('#pbbox'); if (!el) return;
    let form = '';
    const E = pb.edit;
    if (E) {
      const g = E.g, v = (k) => esc(g[k] || '');
      const chips = (name, list, sel, lab) => '<div class="pb-chips">' + list.map((x) => '<button type="button" class="' + (sel.indexOf(x) >= 0 ? 'on' : '') + '" data-pbchip="' + name + '" data-v="' + x + '">' + esc(lab(x)) + '</button>').join('') + '</div>';
      const imgs = (ids, k, max) => '<div class="pb-imgs">' + ids.map((id) => '<span class="pb-img"><img src="' + esc(imgUrl(id)) + '" alt=""><button type="button" data-pbrm="' + k + '" data-v="' + id + '" aria-label="' + esc(t('pb_rm')) + '">×</button></span>').join('') +
        (ids.length < max ? '<label class="pb-add"><input type="file" accept="image/png,image/jpeg,image/webp" data-pbimg="' + k + '"' + (k === 'shots' ? ' multiple' : '') + '><span>+ ' + esc(t('pb_add_img')) + '</span></label>' : '') + '</div>';
      form = '<form class="pb-form pxc" id="pbform" novalidate><div class="pb-cols"><div>' +
        '<h3>' + esc(E.id ? t('pb_edit') + ': ' + (g.title || '') : t('pb_new')) + '</h3>' +
        (E.row && E.row.live ? '<p class="pass-hint">' + esc(t('pb_edit_live')) + '</p>' : '') +
        fld('title', '<input name="title" maxlength="60" value="' + v('title') + '">', 1) +
        fld('kind', '<div class="pb-chips">' + ['games', 'mods', 'tools'].map((k) => '<button type="button" class="' + (g.kind === k ? 'on' : '') + '" data-pbkind="' + k + '">' + esc(t('cat_' + k)) + '</button>').join('') + '</div>', 1) +
        (g.kind === 'mods' ? fld('forGame', '<input name="forGame" maxlength="40" value="' + v('forGame') + '" placeholder="Minecraft">', 1) : '') +
        fld('genre', chips('genres', GENRES, g.genres, (x) => t('g_' + x))) +
        fld('short', '<input name="short" maxlength="140" value="' + v('short') + '">', 1) +
        fld('about', '<textarea name="about" rows="6" maxlength="3000">' + v('about') + '</textarea>', 1, t('pb_h_about')) +
        fld('feats', '<textarea name="feats" rows="4" maxlength="700">' + esc((g.feats || []).join('\n')) + '</textarea>') +
        fld('how', '<textarea name="how" rows="3" maxlength="600">' + v('how') + '</textarea>') +
        fld('cover', imgs(g.cover ? [g.cover] : [], 'cover', 1), 1, t('pb_h_cover')) +
        fld('shots', imgs(g.shots, 'shots', 6)) +
        fld('plat', chips('plat', PLATS, g.plat, (x) => PLAT_N[x] || t('pb_pl_web'))) +
        fld('play', '<input name="play" type="url" inputmode="url" maxlength="400" placeholder="https://…" value="' + v('play') + '">', 0, t('pb_h_play')) +
        fld('links', '<div class="pb-links">' + g.links.map((l, i) => '<div class="pb-link"><select data-pblk="' + i + '">' + LINKK.map((k) => '<option value="' + k + '"' + (l.k === k ? ' selected' : '') + '>' + esc(linkName(k)) + '</option>').join('') + '</select>' +
          '<input type="url" inputmode="url" maxlength="400" placeholder="https://…" data-pblu="' + i + '" value="' + esc(l.url || '') + '"><button type="button" class="pb-x" data-pblrm="' + i + '" aria-label="' + esc(t('pb_rm')) + '">×</button></div>').join('') +
          (g.links.length < 4 ? '<button type="button" class="btn btn-o pb-more" data-pbladd>+ ' + esc(t('pb_add_link')) + '</button>' : '') + '</div>', 1, t('pb_h_links')) +
        fld('video', '<input name="video" type="url" inputmode="url" maxlength="400" placeholder="https://youtu.be/…" value="' + v('video') + '">') +
        fld('langs', chips('langs', GLANGS, g.langs, (x) => (x === 'none' ? t('pb_nolang') : LANG_N[x])), 1, t('pb_h_langs')) +
        '<div class="pb-two">' + fld('version', '<input name="version" maxlength="20" value="' + v('version') + '" placeholder="1.0">') +
        fld('price', '<input name="price" type="number" inputmode="numeric" min="0" max="5000" step="1" value="' + (g.price || '') + '" placeholder="0">') + '</div>' +
        '<p class="pass-hint pb-ph">' + esc(t('pb_h_price')) + (wal.tg ? '' : ' ' + esc(t('pb_h_price_tg'))) + '</p>' +
        (pb.dev ? '' : fld('dev', '<input name="dev" maxlength="40" value="' + v('dev') + '">')) +
        fld('contact', '<input name="contact" maxlength="120" value="' + v('contact') + '" placeholder="@telegram / e-mail">') +
        fld('age', '<div class="pb-chips">' + [0, 16, 18].map((a) => '<button type="button" class="' + ((g.age18 ? 18 : g.age16 ? 16 : 0) === a ? 'on' : '') + '" data-pbage="' + a + '">' + esc(a ? a + '+' : t('pb_age_0')) + '</button>').join('') + '</div>', 0, t('pb_h_age')) +
        '<label class="pb-check" data-f="agree"><input type="checkbox" name="agree"' + (g.agree ? ' checked' : '') + '><span>' + esc(t('pb_f_agree')) + ' *</span></label>' +
        '<p class="pb-msg" id="pbmsg" role="status">' + esc(pb.msg) + '</p>' +
        '<div class="pb-go"><button class="btn btn-w" type="button" data-pbsend' + (pb.busy ? ' disabled' : '') + '>' + esc(t('pb_send')) + '</button><button class="btn btn-o" type="button" data-pbsave' + (pb.busy ? ' disabled' : '') + '>' + esc(t('pb_save')) + '</button><button class="btn btn-o" type="button" data-pbcancel>' + esc(t('close')) + '</button></div>' +
        '</div><aside class="pb-prev"><div class="kicker">' + esc(t('pb_preview')) + '</div><div class="grid" id="pbtile"></div></aside></div></form>';
    }
    const tabs = ['home', 'games', 'mods', 'money', 'rules'];
    el.innerHTML = E ? form :
      !pb.dev ? (pb.list === null && acct ? '<p class="pass-hint">' + esc(t('rev_load')) + '</p>' : devIntro() + (pb.list && pb.list.length ? '<div class="pb-list pxc"><h3>' + esc(t('pb_mine')) + '</h3><div class="pb-mine">' + pb.list.map(pbRow).join('') + '</div></div>' : '')) :
      '<div class="dv-head pxc"><div class="dv-me"><span class="mark">' + esc((pb.dev.name || '?').slice(0, 1).toUpperCase()) + '</span><div><b>' + esc(pb.dev.name) + '</b><small>' + esc(t('b_dev')) + (pb.dev.site ? ' · ' + esc(pb.dev.site.replace(/^https:\/\/(www\.)?/, '').replace(/\/$/, '')) : '') + '</small>' +
        '<button class="linkbtn" type="button" data-dvedit>' + esc(t('dv_edit')) + '</button></div></div>' +
        '<div class="dv-new"><button class="btn btn-w" type="button" data-pbnew="games">+ ' + esc(t('dv_new_game')) + '</button><button class="btn btn-o" type="button" data-pbnew="mods">+ ' + esc(t('dv_new_mod')) + '</button></div></div>' +
      (pb.devForm ? '<div class="pxc dv-edit">' + devFormHtml() + '</div>' : '') +
      '<div class="dv-tabs" role="tablist">' + tabs.map((k) => '<button type="button" role="tab" aria-selected="' + (pb.tab === k) + '" class="' + (pb.tab === k ? 'on' : '') + '" data-dvtab="' + k + '">' + esc(t('dv_t_' + k)) + '</button>').join('') + '</div>' +
      '<div class="dv-body pxc">' + devTab() + '</div>';
    if (E) { prevTile(); bindForm(); }
  }
  function readForm() {
    const f = $('#pbform'), g = pb.edit && pb.edit.g; if (!f || !g) return;
    ['title', 'forGame', 'short', 'about', 'how', 'play', 'video', 'version', 'dev', 'contact'].forEach((k) => { const i = f.elements[k]; if (i) g[k] = i.value; });
    if (f.elements.price) { const n = Math.round(+f.elements.price.value || 0); g.price = n >= 10 ? Math.min(5000, n) : 0; }
    g.feats = (f.elements.feats ? f.elements.feats.value : '').split('\n');
    g.agree = !!(f.elements.agree && f.elements.agree.checked);
    g.links = g.links.map((l, i) => ({ k: (f.querySelector('[data-pblk="' + i + '"]') || {}).value || l.k, url: ((f.querySelector('[data-pblu="' + i + '"]') || {}).value || '').trim() }));
  }
  function prevTile() {
    const b = $('#pbtile'); if (!b || !pb.edit) return;
    const p = ugcP(Object.assign({}, pb.edit.g, { id: 'u-preview0', feats: [] }));
    b.innerHTML = tile(p).replace(' reveal', ' in').replace(/data-open="[^"]*"/, '').replace(/<button class="heart[\s\S]*?<\/button>/, '');
  }
  let prevT = 0;
  function bindForm() {
    const f = $('#pbform');
    f.addEventListener('input', () => { clearTimeout(prevT); prevT = setTimeout(() => { readForm(); prevTile(); }, 250); });
    f.querySelectorAll('[data-pbimg]').forEach((i) => i.addEventListener('change', () => addImgs(i.dataset.pbimg, [...i.files])));
  }
  // картинка → WebP (JPEG, если браузер не умеет) не больше ~450 КБ; обложка — обрезка 16:9
  function shrink(file, cover) {
    return new Promise((res, rej) => {
      const u = URL.createObjectURL(file), im = new Image();
      im.onload = async () => {
        URL.revokeObjectURL(u);
        let sw = im.naturalWidth, sh = im.naturalHeight, sx = 0, sy = 0;
        if (!sw || !sh) return rej(new Error('img'));
        if (cover) { const r = 16 / 9; if (sw / sh > r) { const w = sh * r; sx = (sw - w) / 2; sw = w; } else { const h = sw / r; sy = (sh - h) / 2; sh = h; } }
        let max = cover ? 1280 : 1600, q = 0.85;
        for (let k = 0; k < 6; k++) {
          const s = Math.min(1, max / Math.max(sw, sh)), cv = document.createElement('canvas');
          cv.width = Math.round(sw * s); cv.height = Math.round(sh * s);
          const c2 = cv.getContext('2d'); c2.fillStyle = '#000'; c2.fillRect(0, 0, cv.width, cv.height); c2.drawImage(im, sx, sy, sw, sh, 0, 0, cv.width, cv.height);
          let blob = await new Promise((r) => cv.toBlob(r, 'image/webp', q));
          if (!blob || blob.type !== 'image/webp') blob = await new Promise((r) => cv.toBlob(r, 'image/jpeg', q));
          if (blob && blob.size <= 460 * 1024) return res(blob);
          q -= 0.1; max = Math.round(max * 0.85);
        }
        rej(new Error('big'));
      };
      im.onerror = () => { URL.revokeObjectURL(u); rej(new Error('read')); };
      im.src = u;
    });
  }
  const b64 = (blob) => new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(String(r.result).split(',')[1]); r.onerror = rej; r.readAsDataURL(blob); });
  async function addImgs(k, files) {
    if (!pb.edit || !files.length) return;
    readForm(); const g = pb.edit.g;
    pb.busy = true; pb.msg = t('pb_up'); renderPublish();
    try {
      await ensureAcct();
      for (const f of files.slice(0, k === 'cover' ? 1 : 6 - g.shots.length)) {
        let blob; try { blob = await shrink(f, k === 'cover'); } catch (e) { pb.msg = t('pb_bad_img'); continue; }
        let j = null;
        for (let a = 0; a < 3 && !(j && j.ok); a++) { try { j = await api('img', 'POST', { data: await b64(blob) }); } catch (e) { j = null; } if (!(j && j.ok)) await new Promise((r) => setTimeout(r, 1000 * (a + 1))); }   // мобильный интернет — до трёх попыток
        if (!j || !j.ok) { pb.msg = j && j.err === 'img' ? t('pb_bad_img') : t('pb_img_err'); break; }
        if (k === 'cover') g.cover = j.id; else g.shots.push(j.id);
        pb.msg = '';
      }
    } catch (e) { pb.msg = t('pb_img_err'); }
    pb.busy = false; renderPublish();
  }
  async function saveGame(sendIt) {
    if (!pb.edit || pb.busy) return;
    readForm();
    const g = pb.edit.g;
    pb.busy = true; pb.msg = ''; renderPublish();
    try {
      await ensureAcct();
      const j = await api('mygame' + (pb.edit.id ? '/' + pb.edit.id : ''), 'POST', { game: g, send: !!sendIt });
      if (j.game) { pb.edit.id = j.game.id; pb.edit.row = j.game; const i = (pb.list || []).findIndex((x) => x.id === j.game.id); if (i >= 0) pb.list[i] = j.game; else (pb.list = pb.list || []).push(j.game); }
      if (j.err === 'link') { pb.msg = t('pb_h_price_tg'); }
      else if (j.err === 'dev' || j.err === 'login') { pb.msg = t(j.err === 'dev' ? 'dv_need_dev' : 'dv_login_d'); if (j.err === 'login') pb.can = false; pb.dev = null; }
      else if (j.err === 'missing') { pb.msg = t('pb_need').replace('%s', j.missing.map((k) => t(k === 'links' ? 'pb_f_links' : k === 'agree' ? 'pb_f_agree_s' : 'pb_f_' + k)).join(', ')); pb.miss = j.missing; }
      else if (!j.ok) throw new Error(j.err || 'save');
      else if (sendIt) { pb.msg = ''; pb.tab = g.kind === 'mods' ? 'mods' : 'games'; pb.edit = null; note('✓ ' + t(j.game && j.game.state === 'live' ? 'pb_live_now' : 'pb_sent')); if (j.game && j.game.state === 'live') loadUgc(); if (!me.f.modder) { me.f.modder = 1; gain(20); } pb.toTabs = true; }
      else pb.msg = '✓ ' + t('pb_saved');
    } catch (e) { pb.msg = t(e.message === 'many' ? 'pb_many' : 'rev_err'); }
    pb.busy = false; renderPublish();
    if (pb.toTabs) { pb.toTabs = false; const x = $('.dv-tabs'); if (x) x.scrollIntoView({ block: 'start' }); }
    (pb.miss || []).forEach((k) => { const x = document.querySelector('#pbform [data-f="' + k + '"]'); if (x) x.classList.add('miss'); }); pb.miss = null;
    const m = $('#pbmsg'); if (m && pb.msg) m.scrollIntoView({ block: 'center' });
  }
  // заработок автора и вывод
  function moneyBox(always) {
    const m = pb.money;
    if (!always && (!pb.list || !pb.list.length)) return '';
    if (!m || !m.tg) return '<div class="pb-money"><h4>' + esc(t('pb_money_t')) + '</h4><p class="pass-hint">' + esc(t('pb_money_tg')) + '</p><button class="btn btn-o" type="button" data-sponsor>' + esc(t('pb_link_tg')) + '</button></div>';
    return '<div class="pb-money"><h4>' + esc(t('pb_money_t')) + '</h4><div class="pb-mrow"><div><small>' + esc(t('pb_earned')) + '</small><b>⭐ ' + m.earned + '</b></div><div><small>' + esc(t('pb_can')) + '</small><b>⭐ ' + m.can + '</b></div>' +
      (m.wait ? '<div><small>' + esc(t('pb_waiting')) + '</small><b>⭐ ' + m.wait + '</b></div>' : '') + '</div><p class="pass-hint">' + esc(t('pb_money_d').replace('%m', m.min)) + '</p>' +
      (m.can >= m.min ? '<div class="code"><input id="payhow" maxlength="200" autocomplete="off" placeholder="' + esc(t('pb_pay_ph')) + '"><button class="btn btn-w" type="button" data-payout>' + esc(t('pb_pay')) + '</button></div>' : '') +
      '<p class="pass-hint" id="paymsg" role="status"></p></div>';
  }
  async function payout(b) {
    const how = ($('#payhow') || {}).value || '', msg = $('#paymsg');
    if (how.trim().length < 4) { if (msg) msg.textContent = t('pb_pay_ph'); return; }
    b.disabled = true;
    try { const j = await api('payout', 'POST', { how }); if (j.money) pb.money = j.money;
      if (!j.ok) throw new Error(j.err || 'pay');
      pull(); renderPublish(); note('✓ ' + t('pb_pay_ok')); }
    catch (e) { b.disabled = false; if (msg) msg.textContent = t(e.message === 'min' ? 'pb_pay_min' : 'rev_err').replace('%m', (pb.money || {}).min || 500); }
  }
  async function promote(id, b) {
    if (!b.dataset.sure) { b.dataset.sure = '1'; b.textContent = t('w_sure').replace('%n', 300); b.classList.add('sure'); clearTimeout(b._t); b._t = setTimeout(() => { if (b.isConnected) renderPublish(); }, 4000); return; }
    clearTimeout(b._t); b.disabled = true;
    try { const j = await api('promo', 'POST', { id });
      if (!j.ok) { pb.msg = ''; renderPublish(); return note(t(j.err === 'money' ? 'w_money' : j.err === 'full' ? 'pb_promo_full' : j.err === 'link' ? 'w_link' : 'rev_err')); }
      pull(); loadMine(); loadUgc(); note('📣 ' + t('pb_promo_ok')); }
    catch (e) { renderPublish(); note(t('rev_err')); }
  }
  function pbClick(g) {
    if (g('[data-payout]')) { payout(g('[data-payout]')); return true; }
    if (g('[data-pbpromo]')) { promote(g('[data-pbpromo]').dataset.pbpromo, g('[data-pbpromo]')); return true; }
    if (g('[data-pbnew]')) { const k = g('[data-pbnew]').dataset.pbnew; editGame(null, k === 'mods' || view === 'workshop' ? 'mods' : 'games'); return true; }
    if (g('[data-dvtab]')) { pb.tab = g('[data-dvtab]').dataset.dvtab; renderPublish(); return true; }
    if (g('[data-dvedit]')) { pb.devForm = !pb.devForm; pb.devMsg = ''; renderPublish(); return true; }
    if (g('[data-dvcancel]')) { pb.devForm = false; pb.devMsg = ''; renderPublish(); return true; }
    if (g('[data-dvsave]')) { saveDev(); return true; }
    if (g('[data-pbedit]')) { editGame(g('[data-pbedit]').dataset.pbedit); return true; }
    if (!pb.edit) return false;
    const G = pb.edit.g;
    if (g('[data-pbage]')) { readForm(); const a = +g('[data-pbage]').dataset.pbage; G.age16 = a >= 16; G.age18 = a === 18; renderPublish(); return true; }
    if (g('[data-pbkind]')) { readForm(); G.kind = g('[data-pbkind]').dataset.pbkind; renderPublish(); return true; }
    if (g('[data-pbchip]')) { readForm(); const b = g('[data-pbchip]'), arr = G[b.dataset.pbchip], v = b.dataset.v, i = arr.indexOf(v);
      if (i >= 0) arr.splice(i, 1); else if (b.dataset.pbchip !== 'genres' || arr.length < 3) arr.push(v);
      if (b.dataset.pbchip === 'langs') G.langs = v === 'none' && i < 0 ? ['none'] : G.langs.filter((x) => x !== 'none');
      renderPublish(); return true; }
    if (g('[data-pbrm]')) { readForm(); const b = g('[data-pbrm]'); if (b.dataset.pbrm === 'cover') G.cover = ''; else G.shots = G.shots.filter((x) => x !== b.dataset.v); renderPublish(); return true; }
    if (g('[data-pbladd]')) { readForm(); G.links.push({ k: 'dl', url: '' }); renderPublish(); return true; }
    if (g('[data-pblrm]')) { readForm(); G.links.splice(+g('[data-pblrm]').dataset.pblrm, 1); if (!G.links.length) G.links.push({ k: 'itch', url: '' }); renderPublish(); return true; }
    if (g('[data-pbsave]')) { saveGame(false); return true; }
    if (g('[data-pbsend]')) { saveGame(true); return true; }
    if (g('[data-pbcancel]')) { pb.edit = null; pb.msg = ''; renderPublish(); return true; }
    return false;
  }

  /* ---------- страница проекта ---------- */
  // 7 дек (владелец: «всё можно, если 18+, как в Стиме»): игры авторов с меткой 18+ — обложка размыта, страница после «Мне есть 18»
  let adultMem = false;
  function adultOk() { if (adultMem) return true; try { return localStorage.getItem('yg_18') === '1'; } catch (e) { return false; } }
  function askAdult(yes) {
    const old = $('#agegate'); if (old) old.remove();
    const d = document.createElement('div'); d.id = 'agegate'; d.className = 'agegate'; d.setAttribute('role', 'dialog'); d.setAttribute('aria-modal', 'true');
    d.innerHTML = '<div class="agebox pxc"><b class="tag age">18+</b><h3>' + esc(t('ag_t')) + '</h3><p>' + esc(t('ag_d')) + '</p><div class="pb-go"><button class="btn btn-w" type="button" data-ageyes>' + esc(t('ag_yes')) + '</button><button class="btn btn-o" type="button" data-ageno>' + esc(t('ag_no')) + '</button></div></div>';
    d.addEventListener('click', (e) => {
      if (e.target.closest('[data-ageyes]')) { adultMem = true; try { localStorage.setItem('yg_18', '1'); } catch (x) {} d.remove(); renderGrid(); observe(); yes(); }
      else if (e.target.closest('[data-ageno]') || e.target === d) { d.remove(); if (/^#u-/.test(location.hash)) history.replaceState(null, '', location.pathname + location.search); }
    });
    document.body.appendChild(d); const b = d.querySelector('[data-ageyes]'); if (b) b.focus();
  }
  function openSheet(id, push) {
    const p = P(id);
    if (!p) return;
    if (p.age18 && !adultOk() && !p.preview) return askAdult(() => openSheet(id, push));
    const list = p.shotsByLang ? (p.shotsByLang[lang] || (CIS_L.indexOf(lang) >= 0 ? p.shotsByLang.ru : p.shotsByLang.en)) : p.shots;   // скриншотов на языке нет — русские для СНГ, иначе английские (нет английских — без скриншотов)
    const shots = list && list.length ? list : null;
    const card = $('#sheetcard');
    card.innerHTML =
      '<button class="sheet-x" data-close aria-label="' + t('close') + '">×</button>' +
      '<div class="sh-top"><div class="gal"><div class="gal-main" id="galmain">' + (shots ? '<img src="' + shots[0] + '" alt="">' : media(p)) + '</div>' +
      (shots && shots.length > 1 ? '<div class="gal-row">' + shots.map((s, i) => '<button class="' + (i ? '' : 'on') + '" data-shot="' + s + '"><img src="' + s + '" alt="" loading="lazy"></button>').join('') + '</div>' : '') +
      '</div><div class="sh-info"><div class="type">' + esc(T(p.type)) + '</div><h2' + nl(p) + '>' + esc(T(p.name)) + '</h2><p class="hook">' + esc(T(p.hook)) + '</p><p class="about">' + esc(T(p.about)) + '</p>' +
      '<div class="meta">' + (p.version ? '<div><small>' + t('version') + '</small><b>' + esc(p.version) + '</b></div>' : '') + '<div><small>' + t('platforms') + '</small><b>' + esc(T(p.platforms)) + '</b></div>' +
      (p.ugc ? '<div><small>' + t('dev') + '</small><b class="ugc-dev">' + avatar(p.dev + p.devSeed) + esc(p.dev) + '</b></div><div><small>' + t('pub') + '</small><b>' + esc(t('pub_ugc')) + '</b></div>' :
      '<div><small>' + t('dev') + '</small><b><a href="' + SUPPORT.channel + '" target="_blank" rel="noopener" lang="en">Yompix Games</a></b></div><div><small>' + t('pub') + '</small><b>' + esc(t('pub_self')) + '</b></div>') +
      (p.langs ? '<div><small>' + t('langs') + '</small><b>' + esc(t('langs_n').replace('%n', p.langs)) + '</b></div>' : p.langsTxt ? '<div><small>' + t('langs') + '</small><b>' + esc(p.langsTxt) + '</b></div>' : '') +
      (p.price ? '<div><small>' + esc(t('g_price')) + '</small><b>⭐ ' + p.price + '</b></div>' : '') +
      (NEWS_L.filter((n) => n.id === p.id)[0] ? '<div><small>' + t('upd') + '</small><b>' + esc(fmtDate(NEWS_L.filter((n) => n.id === p.id)[0].d)) + '</b></div>' : '') + '</div>' +
      '<div class="cta">' + (p.locked && !p.preview ? '<button class="btn btn-w" type="button" data-gbuy="' + p.id + '">' + DL + esc(t('g_buy')) + ' · ⭐ ' + p.price + '</button>' : btns(p)) + (p.preview ? '' : wishBtn(p.id)) + '</div>' +
      (p.owned ? '<p class="ugc-note ok">✓ ' + esc(t('g_owned')) + '</p>' : p.locked && !p.preview ? '<p class="ugc-note">' + esc(t('g_buy_note')) + '</p>' : '') +
      '<p class="pass-hint" id="gmsg" role="status"></p>' +
      (p.ugc && !p.preview ? '<div class="g-tip"><small>' + esc(t('g_tip')) + '</small>' + [10, 25, 50, 100].map((n) => '<button type="button" class="btn btn-o" data-gtip="' + n + '">⭐ ' + n + '</button>').join('') + '</div>' : '') +
      (p.ugc ? '<p class="ugc-note">' + esc(t(p.preview ? 'pv_banner' : 'ugc_note')) + (p.preview ? '' : ' <button type="button" class="linkbtn" data-greport>' + esc(t('g_report')) + '</button>') + '</p><div class="g-rep" id="grep" hidden></div>' : '') + '</div></div>' +
      '<div class="sh-bottom"><div><h4>' + t('features') + '</h4><ul class="feat">' + (T(p.features) || []).map((f) => '<li>' + esc(f) + '</li>').join('') + '</ul></div>' +
      (T(p.how) ? '<div><h4>' + t('how') + '</h4><p>' + esc(T(p.how)) + '</p></div>' : '') + '</div>' + (p.preview ? '' : '<div class="sh-rev" id="revbox"></div>') + sheetExtra(p);
    $('#sheet').hidden = false;
    if (!p.preview) { see(id); loadReviews(id); }
    if (p.ugc && !p.preview && API) api('gview', 'POST', { id }).catch(() => {});
    if (p.locked && acct && !p.preview && !unlockTried[id]) { unlockTried[id] = 1; unlock(id, true); }
    document.body.classList.add('lock');
    fitGal();
    card.scrollTop = 0;
    if (push !== false) history.replaceState(null, '', '#' + id);
  }
  /* 5 дек: платные игры авторов — звёздами с кошелька сайта; ссылки на файлы даёт сервер только купившему */
  const unlockTried = {};
  const gmsg = (k, act) => { const m = $('#gmsg'); if (m) m.innerHTML = esc(k) + (act ? ' <button type="button" class="linkbtn" data-topup>' + esc(t('w_top')) + '</button>' : ''); };
  async function unlock(id, quiet) {
    try { const j = await api('gamelinks/' + id); if (!j.ok) return false;
      unlocked[id] = { play: j.play, links: j.links }; applyUgc(); if (!$('#sheet').hidden && location.hash.slice(1) === id) openSheet(id, false); return true; }
    catch (e) { if (!quiet) gmsg(t('rev_err')); return false; }
  }
  async function gpay(id, kind, amount, b) {
    const p = P(id); if (!p) return;
    if (!b.dataset.sure) { const keep = b.innerHTML; b.dataset.sure = '1'; b.textContent = t('w_sure').replace('%n', kind === 'tip' ? amount : p.price); b.classList.add('sure');
      clearTimeout(b._t); b._t = setTimeout(() => { if (b.isConnected) { b.innerHTML = keep; b.classList.remove('sure'); delete b.dataset.sure; } }, 4000); return; }
    clearTimeout(b._t); b.disabled = true;
    try {
      await ensureAcct();
      const j = await api('pay', 'POST', { id, kind, amount });
      if (typeof j.bal === 'number') { wal.bal = j.bal; passChip(); }
      if (!j.ok) { b.disabled = false; return gmsg(t(j.err === 'link' ? 'w_link' : j.err === 'money' ? 'w_money' : j.err === 'own' ? 'g_own' : j.err === 'notip' ? 'g_notip' : 'rev_err'), j.err === 'link' || j.err === 'money'); }
      pull();
      if (kind === 'buy') { unlocked[id] = { play: j.play, links: j.links }; applyUgc(); own(id); openSheet(id, false); note('✓ ' + t('g_bought')); thanks(innerWidth / 2, innerHeight / 2); }
      else { gmsg('💛 ' + t('g_tip_ok')); b.disabled = false; delete b.dataset.sure; b.classList.remove('sure'); b.textContent = '⭐ ' + amount; }
    } catch (e) { b.disabled = false; gmsg(t('rev_err')); }
  }
  async function greport(id, why) {
    const box = $('#grep');
    try { await ensureAcct(); const j = await api('report', 'POST', { id, why }); if (!j.ok && j.err !== 'own') throw new Error('r');
      if (box) { box.hidden = false; box.innerHTML = '<p class="pass-hint">✓ ' + esc(t(j.err === 'own' ? 'g_own' : 'g_rep_ok')) + '</p>'; } }
    catch (e) { if (box) box.insertAdjacentHTML('beforeend', '<p class="pass-hint">' + esc(t('rev_err')) + '</p>'); }
  }
  function fitGal() {
    const g = $('#galmain'), im = g && g.querySelector('img');
    if (!im) { if (g) g.classList.remove('tall'); return; }
    const set = () => g.classList.toggle('tall', im.naturalHeight > im.naturalWidth);
    if (im.complete) set(); else im.onload = set;
  }
  function closeSheet() { if (ml) ml.step = 'in';
    stopLogin();
    $('#sheet').hidden = true;
    document.body.classList.remove('lock');
    if (P(location.hash.slice(1))) history.replaceState(null, '', view === 'projects' ? location.pathname + location.search : '#' + view);
  }

  /* ---------- поддержка ---------- */
  // способы поддержки по странам (28 ноя, владелец): Украина — банка Monobank первой; Россия и СНГ — крипта (USDT) и звёзды Telegram; другие страны — карта (Ko-fi/PayPal).
  // Страна — по часовому поясу (REGION); вкладками можно переключить. Пустой способ в data.js не показывается
  const SUP_REG = { ua: 'ua', ru: 'cis', kz: 'cis', by: 'cis', kg: 'cis', uz: 'cis', tj: 'cis', tm: 'cis', am: 'cis', az: 'cis', md: 'cis' };
  let supReg = SUP_REG[REGION] || 'world';   // пока страна по IP не пришла — по часовому поясу
  const SUP_ORDER = { ua: ['don', 'mono', 'stars', 'pp', 'buy', 'crypto', 'channel'], cis: ['don', 'crypto', 'stars', 'channel'], world: ['don', 'pp', 'world', 'stars', 'buy', 'crypto', 'channel'] };
  // валюта посетителя (29 ноя, владелец: «японец платит в иенах»): страна — из языка браузера (ja-JP → JP), иначе из часового пояса; суммы — 3/5/10/25 $ по курсу
  const CUR = { JP: 'JPY', US: 'USD', GB: 'GBP', CA: 'CAD', AU: 'AUD', NZ: 'NZD', CH: 'CHF', PL: 'PLN', CZ: 'CZK', HU: 'HUF', SE: 'SEK', NO: 'NOK', DK: 'DKK', BR: 'BRL', MX: 'MXN', CN: 'CNY', HK: 'HKD',
    TW: 'TWD', SG: 'SGD', MY: 'MYR', TH: 'THB', PH: 'PHP', IL: 'ILS', KR: 'KRW', TR: 'TRY', IN: 'INR', UA: 'UAH', KZ: 'KZT', ID: 'IDR', VN: 'VND', AR: 'ARS', CL: 'CLP', CO: 'COP', ZA: 'ZAR', AE: 'AED', SA: 'SAR', RO: 'RON', BG: 'BGN', GE: 'GEL', MD: 'MDL' };
  const EUR = 'AT BE CY DE EE ES FI FR GR HR IE IT LT LU LV MT NL PT SI SK'.split(' ');
  const PP_OK = 'AUD BRL CAD CNY CZK DKK EUR HKD HUF ILS JPY MYR MXN TWD NZD NOK PHP PLN GBP SGD SEK CHF THB USD'.split(' ');   // валюты, в которых платит PayPal
  const TZC = { 'Asia/Tokyo': 'JP', 'Asia/Seoul': 'KR', 'Asia/Shanghai': 'CN', 'Asia/Hong_Kong': 'HK', 'Asia/Taipei': 'TW', 'Asia/Singapore': 'SG', 'Asia/Kolkata': 'IN', 'Europe/London': 'GB', 'Europe/Warsaw': 'PL', 'Europe/Prague': 'CZ',
    'Europe/Budapest': 'HU', 'Europe/Stockholm': 'SE', 'Europe/Oslo': 'NO', 'Europe/Copenhagen': 'DK', 'Europe/Zurich': 'CH', 'Europe/Istanbul': 'TR', 'America/Sao_Paulo': 'BR', 'America/Mexico_City': 'MX', 'Australia/Sydney': 'AU', 'Europe/Kyiv': 'UA', 'Europe/Kiev': 'UA' };
  const country = (() => { for (const l of navigator.languages || [navigator.language || '']) { const m = /-([A-Za-z]{2})$/.exec(l || ''); if (m) return m[1].toUpperCase(); }
    try { const z = Intl.DateTimeFormat().resolvedOptions().timeZone || ''; if (TZC[z]) return TZC[z]; if (/^Europe\//.test(z)) return 'DE'; if (/^America\//.test(z)) return 'US'; } catch (e) {} return 'US'; })();
  let myCur = EUR.indexOf(country) >= 0 ? 'EUR' : CUR[country] || 'USD';
  // 29 ноя (владелец: «по айпи же»): страна посетителя — по IP (api.country.is, запасной ipapi.co); от неё — способы поддержки и валюта. Вкладок нет: каждый видит только своё
  const CIS = 'RU BY KZ KG UZ TJ TM AM AZ MD'.split(' ');
  const setCountry = (cc) => { cc = String(cc || '').toUpperCase(); if (!/^[A-Z]{2}$/.test(cc)) return false;
    supReg = cc === 'UA' ? 'ua' : CIS.indexOf(cc) >= 0 ? 'cis' : 'world'; myCur = EUR.indexOf(cc) >= 0 ? 'EUR' : CUR[cc] || 'USD'; if ($('#ways')) renderSupport(); return true; };
  const geoGet = (u, f) => { const ctl = window.AbortController ? new AbortController() : null; if (ctl) setTimeout(() => ctl.abort(), 3000); return fetch(u, ctl ? { signal: ctl.signal, referrerPolicy: 'no-referrer' } : { referrerPolicy: 'no-referrer' }).then(f); };
  let FX = { USD: 1, EUR: .92, JPY: 150, GBP: .79, PLN: 4, CZK: 23, HUF: 360, SEK: 10.5, NOK: 10.7, DKK: 6.9, CHF: .88, CAD: 1.37, AUD: 1.52, NZD: 1.68, BRL: 5.6, MXN: 18, CNY: 7.2, HKD: 7.8, TWD: 32, SGD: 1.34, MYR: 4.5, THB: 35, PHP: 57, ILS: 3.7, KRW: 1380, TRY: 34, INR: 84, UAH: 41.5, KZT: 500 };   // запасной курс; свежий — с open.er-api.com
  // 16 дек (защита «Друзей»): страну по IP и курс валют спрашиваем у чужих сайтов только когда человек открыл «Поддержать», а не при каждом заходе —
  // иначе каждый посетитель (и в анонимных «Друзьях» тоже) светит свой IP трём сторонним сервисам
  let geoAsked = false;
  function geoLoad() {
    if (geoAsked) return; geoAsked = true;
    try { geoGet('https://api.country.is/', (r) => r.json()).then((j) => { if (!setCountry(j && j.country)) throw 0; })
      .catch(() => geoGet('https://ipapi.co/country/', (r) => r.text()).then((c) => setCountry(c.trim())).catch(() => {})); } catch (e) {}
    try { fetch('https://open.er-api.com/v6/latest/USD', { referrerPolicy: 'no-referrer' }).then((r) => r.json()).then((j) => { if (j && j.rates) { FX = j.rates; if ($('#ways')) renderSupport(); } }).catch(() => {}); } catch (e) {}
  }
  const nice = (v) => { const p = Math.pow(10, Math.max(0, Math.floor(Math.log10(v)) - 1)); const n = Math.round(v / p) * p; return n >= 100 ? Math.round(n / 50) * 50 || n : n; };
  const money = (v, c) => { try { return new Intl.NumberFormat(lang, { style: 'currency', currency: c, maximumFractionDigits: 0 }).format(v); } catch (e) { return v + ' ' + c; } };
  // «спасибо» (29 ноя, владелец: «красивая анимация, когда человек поддержал»): из точки нажатия вылетают пиксельные сердца, монеты и звёзды,
  // в центре — пиксельная надпись «СПАСИБО!» с маскотом в короне. Без звука, ~2,5 с, не мешает перейти на страницу оплаты
  function thanks(x, y) {
    if (matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const old = document.getElementById('thx'); if (old) old.remove();
    const W = innerWidth, H = innerHeight, cv = document.createElement('canvas'), dpr = Math.min(2, devicePixelRatio || 1);
    cv.id = 'thx'; cv.width = W * dpr; cv.height = H * dpr; cv.style.cssText = 'position:fixed;inset:0;width:100%;height:100%;z-index:9999;pointer-events:none';
    document.body.appendChild(cv); const g = cv.getContext('2d'); g.scale(dpr, dpr); g.imageSmoothingEnabled = false;
    const HEART = ['01100110', '11111111', '11111111', '01111110', '00111100', '00011000'], COIN = ['0011100', '0111110', '1101011', '1101011', '1101011', '0111110', '0011100'], STAR = ['0001000', '0011100', '1111111', '0111110', '0110110', '1100011'];
    const SPR = [[HEART, '#ff3b5c'], [HEART, '#ff7a90'], [COIN, '#ffd23f'], [STAR, '#ffffff'], [STAR, '#7cf2ff']];
    x = x || W / 2; y = y || H / 2; const P = [];
    for (let i = 0; i < 70; i++) { const a = Math.random() * Math.PI * 2, v = 4 + Math.random() * 9; const s = SPR[i % SPR.length];
      P.push({ x, y, vx: Math.cos(a) * v, vy: Math.sin(a) * v - 6, px: 2 + (Math.random() * 3 | 0), sp: s[0], c: s[1], r: (Math.random() - .5) * .3, life: 1 }); }
    const draw = (sp, c, px, X, Y) => { g.fillStyle = c; for (let j = 0; j < sp.length; j++) for (let i = 0; i < sp[j].length; i++) if (sp[j][i] === '1') g.fillRect(Math.round(X + i * px), Math.round(Y + j * px), px, px); };
    const T0 = performance.now(), word = t('thanks'), sub = t('thanks_d');
    (function frame(tm) { const k = (tm - T0) / 1000; g.clearRect(0, 0, W, H);
      for (const p of P) { p.vy += .32; p.vx *= .985; p.x += p.vx; p.y += p.vy; if (k > 1.6) p.life -= .04; if (p.life > 0) { g.globalAlpha = Math.max(0, p.life); draw(p.sp, p.c, p.px, p.x, p.y); } }
      const a = Math.min(1, k * 4) * (k > 2 ? Math.max(0, 1 - (k - 2) * 2.5) : 1), sc = 1 + Math.max(0, .35 - k) * 1.6;   // надпись: «впрыгивает» и гаснет
      g.globalAlpha = a; g.save(); g.translate(W / 2, H * .42); g.scale(sc, sc); g.textAlign = 'center';
      const fs = Math.min(56, W / 9); g.fillStyle = 'rgba(8,8,12,.82)'; g.fillRect(-Math.min(W * .46, fs * 6.5), -fs * 2.4, Math.min(W * .92, fs * 13), fs * 3.9); g.strokeStyle = '#ffd23f'; g.lineWidth = 3; g.strokeRect(-Math.min(W * .46, fs * 6.5), -fs * 2.4, Math.min(W * .92, fs * 13), fs * 3.9); g.font = fs + 'px Arcade, monospace'; g.fillStyle = '#000'; g.fillText(word, 4, 4); g.fillStyle = '#ffd23f'; g.fillText(word, 0, Math.sin(k * 10) * 3);
      g.font = Math.max(12, fs * .32) + 'px Inter, sans-serif'; g.fillStyle = '#fff'; g.fillText(sub, 0, fs * .95);
      const cr = ['1010101', '1111111', '1111111'], hop = Math.abs(Math.sin(k * 7)) * 14; draw(cr, '#ffd23f', Math.max(4, fs / 10), -Math.max(4, fs / 10) * 3.5, -fs * 1.7 - hop);   // корона маскота подпрыгивает
      g.restore(); g.globalAlpha = 1;
      if (k < 2.6) requestAnimationFrame(frame); else cv.remove(); })(T0);
  }
  function renderSupport() {
    geoLoad();
    const way = (href, ic, k, main) => '<a class="way' + (main ? ' main pxc' : '') + '" href="' + href + '" target="_blank" rel="noopener"><div class="ic">' + ic + '</div><div><b>' + t('w_' + k) + '</b><span>' + t('w_' + k + '_d') + '</span></div><div class="arr">→</div></a>';
    const wallets = [['USDT · TRC20', SUPPORT.usdt_trc20], ['TON · USDT (TON)', SUPPORT.usdt_ton], ['SOL', SUPPORT.sol]].filter((x) => x[1]);
    const W = {
      mono: () => SUPPORT.mono && way(SUPPORT.mono, '₴', 'mono'),
      world: () => SUPPORT.world && way(SUPPORT.world, '💳', 'world'),
      don: () => way('donate/?lang=' + lang, '♥', 'don'),   // 31 дек: своя страница доната (office-dreams/apps/donate)
      stars: () => SUPPORT.stars && way('donate/?m=stars&lang=' + lang, '★', 'stars'),   // платят на странице, без чата с ботом
      buy: () => SUPPORT.buy && way(SUPPORT.buy, '▶', 'buy'),
      channel: () => SUPPORT.channel && way(SUPPORT.channel, '✈', 'free'),
      pp: () => { if (!SUPPORT.paypal) return ''; const c = PP_OK.indexOf(myCur) >= 0 ? myCur : 'USD', r = FX[c] || 1, mail = /^mailto:/.test(SUPPORT.paypal) ? SUPPORT.paypal.slice(7) : '', base = SUPPORT.paypal.replace(/\/+$/, '');
        const ppUrl = (v) => mail ? 'https://www.paypal.com/cgi-bin/webscr?cmd=_xclick&business=' + encodeURIComponent(mail) + '&item_name=' + encodeURIComponent('Yompix Games — support') + '&no_shipping=1&currency_code=' + c + (v ? '&amount=' + v : '') : base + (v ? '/' + v + c : '');
        const chips = [3, 5, 10, 25].map((u) => { const v = c === 'USD' ? u : nice(u * r); return '<a class="amt" href="' + esc(ppUrl(v)) + '" target="_blank" rel="noopener">' + money(v, c) + '</a>'; }).join('') +
          '<a class="amt" href="' + esc(ppUrl(0)) + '" target="_blank" rel="noopener">' + t('w_pp_other') + '</a>';
        return '<div class="way pp"><div class="ic">P</div><div><b>' + t('w_pp') + '</b><span>' + t('w_pp_d') + '</span><div class="amts">' + chips + '</div></div></div>'; },
      crypto: () => wallets.length && '<div class="way crypto"><div class="ic">◈</div><div><b>' + t('w_crypto') + '</b><span>' + (supReg === 'cis' ? t('w_crypto_cis') + ' ' : '') + t('w_crypto_d') + '</span></div><div class="addr">' +
        wallets.map((x) => '<div><em>' + x[0] + '</em><code title="' + esc(x[1]) + '">' + esc(x[1]) + '</code><button data-copy="' + esc(x[1]) + '">' + t('copy') + '</button></div>').join('') + '</div></div>',
    };
    const list = SUP_ORDER[supReg].map((k) => W[k]()).filter(Boolean);
    if (list.length) list[0] = list[0].replace('class="way"', 'class="way main pxc"');   // первый способ своей страны — крупно
    $('#ways').innerHTML = list.join('');
    $('#ways').querySelectorAll('a.way, a.amt, [data-copy]').forEach((a) => a.addEventListener('click', (e) => { thanks(e.clientX, e.clientY); if (!me.f.patron) { me.f.patron = 1; gain(15); } }));
  }
  function renderWall() {
    const list = sponsors && sponsors.list ? sponsors.list : [];
    $('#walltotal').textContent = sponsors && sponsors.count ? t('wall_total').replace('%n', sponsors.count).replace('%s', sponsors.total) : '';
    const items = list.map((s) => '<span class="n">' + esc(s.name) + '<i>' + s.stars + ' ★</i></span>').join('') + '<span class="n you">' + t('wall_you') + '</span>';
    let once = items;
    while (once.length < 1200 && list.length) once += items;
    $('#wall').innerHTML = '<div class="run">' + once + once + '</div>';
  }
  function loadSponsors() {
    if (!window.fetch) return;
    const ctl = window.AbortController ? new AbortController() : null;
    if (ctl) setTimeout(() => ctl.abort(), 8000);
    fetch(SUPPORT.sponsorsApi, ctl ? { signal: ctl.signal } : {}).then((r) => r.json())
      .then((j) => { if (j && j.ok) { sponsors = j; if (j.donate) SUPPORT.stars = j.donate; } })
      .catch(() => {}).then(() => { renderSupport(); renderWall(); if (typeof renderSupX === 'function') renderSupX(); });
  }

  /* ---------- появление при прокрутке ---------- */
  let io = null;
  function observe() {
    const els = document.querySelectorAll('.reveal:not(.in)');
    if (!window.IntersectionObserver || REDUCED) { els.forEach((e) => e.classList.add('in')); return; }
    if (!io) {
      io = new IntersectionObserver((es) => es.forEach((e) => {
        if (!e.isIntersecting) return;
        const el = e.target;
        const sib = el.classList.contains('tile') ? Array.prototype.indexOf.call(el.parentNode.children, el) % 3 : 0;
        el.style.animationDelay = (sib * 0.12) + 's';
        el.classList.add('in');
        io.unobserve(el);
      }), { threshold: 0.12 });
    }
    els.forEach((e) => io.observe(e));
  }

  /* ---------- живой пиксельный фон ---------- */
  function hash(x, y) { const s = Math.sin(x * 127.1 + y * 311.7) * 43758.5453; return s - Math.floor(s); }
  function vnoise(x, y) {
    const xi = Math.floor(x), yi = Math.floor(y), xf = x - xi, yf = y - yi;
    const u = xf * xf * (3 - 2 * xf), v = yf * yf * (3 - 2 * yf);
    const a = hash(xi, yi), b = hash(xi + 1, yi), c = hash(xi, yi + 1), d = hash(xi + 1, yi + 1);
    return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
  }
  const fbm = (x, y) => vnoise(x, y) * 0.55 + vnoise(x * 2.1, y * 2.1) * 0.3 + vnoise(x * 4.3, y * 4.3) * 0.15;
  const bg = { cv: null, ctx: null, fx: null, fctx: null, base: null, W: 0, H: 0, cell: 14, crosses: [], streaks: [] };
  function buildBg() {
    const cv = $('#bg'), fx = $('#fx');
    const W = innerWidth, H = Math.max(innerHeight, screen.height || 0);   // запас по высоте: на телефоне панель браузера прячется
    cv.width = W; cv.height = H; fx.width = W; fx.height = H;
    bg.cv = cv; bg.ctx = cv.getContext('2d'); bg.fx = fx; bg.fctx = fx.getContext('2d'); bg.W = W; bg.H = H;
    bg.cell = W < 700 ? 10 : 14;
    const base = document.createElement('canvas');
    base.width = W; base.height = H;
    const g = base.getContext('2d');
    g.fillStyle = '#050505'; g.fillRect(0, 0, base.width, base.height);
    const C = bg.cell, cols = Math.ceil(W / C), rows = Math.ceil(base.height / C);
    const asp = Math.min(1.6, W / H);
    for (let y = 0; y < rows; y++) {
      for (let x = 0; x < cols; x++) {
        const u = x / cols, v = y / rows;
        const n = fbm(x * 0.09, y * 0.09);
        const jag = (hash(x, y) - 0.5) * 0.05 + (n - 0.5) * 0.14;
        const d = u * 0.62 * asp / 1.6 + v;                       // диагональ, как на картинке
        const band1 = Math.exp(-Math.pow((d - 0.2 + jag) / 0.05, 2));          // светлая полоса слева сверху
        const band2 = Math.exp(-Math.pow((d - 1.25 + jag) / 0.07, 2));         // и справа снизу
        const cloud = Math.exp(-(Math.pow((u - 0.52) / 0.3, 2) + Math.pow((v - 0.38) / 0.16, 2))) * n;   // туманность в центре
        let b = (band1 + band2) * (0.55 + 0.65 * n) + cloud * 0.45 + n * 0.05;
        if (hash(x * 3.1, y * 1.7) > 0.986) b += 0.35;          // одиночные светлые пиксели
        b = Math.min(1, b);
        const lv = Math.round(b * 7) / 7;                         // ступени серого
        if (lv < 0.05) continue;
        const c = Math.round(10 + lv * 215);
        g.fillStyle = 'rgb(' + c + ',' + c + ',' + c + ')';
        g.fillRect(x * C, y * C, C, C);
        if (lv > 0.4) {                                            // крошка на светлых пикселях
          g.fillStyle = 'rgba(0,0,0,.45)';
          for (let k = 0; k < 3; k++) if (hash(x + k, y * 7 + k) > 0.6) g.fillRect(x * C + Math.floor(hash(x, k) * C), y * C + Math.floor(hash(k, y) * C), 2, 2);
        }
      }
    }
    // крупные контурные квадраты — как на референсе
    g.strokeStyle = 'rgba(255,255,255,.1)'; g.lineWidth = 3;
    for (let k = 0; k < 9; k++) {
      const x = Math.floor(hash(k, 9) * cols) * C, y = Math.floor(hash(9, k) * rows) * C;
      const w = (4 + Math.floor(hash(k, 3) * 14)) * C, h = (3 + Math.floor(hash(3, k) * 10)) * C;
      g.strokeRect(x + 0.5, y + 0.5, w, h);
    }
    // зерно поверх — плиткой 128×128 (раньше считалось по каждому пикселю экрана: на слабом ПК это 0,5–1 с «зависания» при открытии)
    const tile = document.createElement('canvas'); tile.width = tile.height = 128; const tg2 = tile.getContext('2d'), tid = tg2.createImageData(128, 128), td = tid.data;
    for (let i = 0; i < td.length; i += 4) { const r = Math.random() < 0.5 ? 0 : 255; td[i] = td[i + 1] = td[i + 2] = r; td[i + 3] = Math.random() * 22; }
    tg2.putImageData(tid, 0, 0); g.fillStyle = g.createPattern(tile, 'repeat'); g.fillRect(0, 0, base.width, base.height);
    bg.base = base;
    bg.ctx.drawImage(base, 0, 0);          // фон рисуется один раз и больше не трогается при прокрутке
    bg.crosses = [];
    for (let k = 0; k < (W < 700 ? 8 : 26); k++) bg.crosses.push({ x: Math.random() * W, y: Math.random() * H, s: 2 + Math.floor(Math.random() * 3), ph: Math.random() * 6, sp: 0.5 + Math.random() * 1.5 });
  }
  // слабый ПК/телефон (≤ 4 ядер или ≤ 4 ГБ памяти): мерцание фона — 20 кадров в секунду вместо 60
  const LOW = (navigator.hardwareConcurrency || 8) <= 4 || (navigator.deviceMemory || 8) <= 4;
  let bgLast = 0;
  function drawBg(ts) {
    requestAnimationFrame(drawBg);
    if (!bg.fctx) return;
    if (LOW && ts - bgLast < 48) return; bgLast = ts;
    const ctx = bg.fctx, W = bg.W, H = bg.H;
    ctx.clearRect(0, 0, W, H);
    // мерцающие пиксельные крестики
    ctx.fillStyle = '#e8e8e4';
    bg.crosses.forEach((c) => {
      const a = REDUCED ? 1 : Math.sin(ts / 1000 * c.sp + c.ph);
      if (a < -0.2) return;
      const s = c.s, x = Math.round(c.x), y = Math.round(c.y);
      ctx.globalAlpha = 0.25 + 0.75 * Math.max(0, a);
      ctx.fillRect(x - s, y - s * 3, s * 2, s * 6);
      ctx.fillRect(x - s * 3, y - s, s * 6, s * 2);
    });
    ctx.globalAlpha = 1;
    // пролетающие диагональные вспышки
    if (!REDUCED && Math.random() < (bg.W < 700 ? 0.005 : 0.012) && bg.streaks.length < 2) bg.streaks.push({ x: W * (0.4 + Math.random() * 0.7), y: -40 + Math.random() * H * 0.5, life: 0 });
    bg.streaks = bg.streaks.filter((s) => s.life < 1);
    bg.streaks.forEach((s) => {
      s.life += 0.022;
      const len = 160, dx = -Math.cos(0.5) * len, dy = Math.sin(0.5) * len;
      const px = s.x + dx * s.life * 3, py = s.y + dy * s.life * 3;
      const gr = ctx.createLinearGradient(px, py, px - dx, py - dy);
      gr.addColorStop(0, 'rgba(255,255,255,' + (0.7 * (1 - s.life)) + ')');
      gr.addColorStop(1, 'rgba(255,255,255,0)');
      ctx.strokeStyle = gr; ctx.lineWidth = 2;
      ctx.beginPath(); ctx.moveTo(px, py); ctx.lineTo(px - dx, py - dy); ctx.stroke();
    });
  }

  /* ---------- заставка: YOMPIX собирается из пикселей ---------- */
  const GLYPH = {
    Y: ['10001', '10001', '01010', '00100', '00100', '00100', '00100'],
    O: ['01110', '10001', '10001', '10001', '10001', '10001', '01110'],
    M: ['10001', '11011', '10101', '10101', '10001', '10001', '10001'],
    P: ['11110', '10001', '10001', '11110', '10000', '10000', '10000'],
    I: ['11111', '00100', '00100', '00100', '00100', '00100', '11111'],
    X: ['10001', '10001', '01010', '00100', '01010', '10001', '10001'],
  };
  function loader() {
    const el = $('#loader');
    let seen = false;
    try { seen = !!sessionStorage.getItem('yg_seen'); sessionStorage.setItem('yg_seen', '1'); } catch (e) { /* приватный режим */ }
    if (REDUCED || seen || /[?&]noloader/.test(location.search)) { el.remove(); return; }
    const cv = $('#loadc'), S = 12, word = 'YOMP';
    cv.width = (word.length * 6 - 1) * S; cv.height = 9 * S;
    const ctx = cv.getContext('2d');
    const px = [];
    word.split('').forEach((ch, i) => GLYPH[ch].forEach((row, y) => row.split('').forEach((b, x) => { if (b === '1') px.push({ x: (i * 6 + x) * S, y: (y + 1) * S, d: Math.random() }); })));
    const ease = (x) => (x <= 0 ? 0 : x >= 1 ? 1 : 1 - Math.pow(1 - x, 3));
    const W = cv.width;
    px.forEach((p) => { p.d = (p.x / W) * 0.7 + p.d * 0.25; });   // слева направо с лёгким разбросом
    let t0 = null;
    function frame(ts) {
      if (t0 === null) t0 = ts;
      const e = (ts - t0) / 1000;
      ctx.clearRect(0, 0, cv.width, cv.height);
      px.forEach((p) => {
        const k = ease((e - p.d * 0.9) / 0.35);              // клетка вырастает за 0.35 с
        if (k <= 0) return;
        const sz = (S - 2) * k, o = (S - 2 - sz) / 2;
        ctx.fillStyle = 'rgba(241,241,238,' + k.toFixed(3) + ')';
        ctx.fillRect(p.x + o, p.y + o, sz, sz);
      });
      if (e < 2.0) requestAnimationFrame(frame);
      else el.classList.add('gone'), setTimeout(() => el.remove(), 800);
    }
    requestAnimationFrame(frame);
  }

  /* ---------- магазин как Steam (5 дек, владелец: «сайт по типу Steam, где можно выложить моды, и фишки») ----------
     Библиотека, желаемое, недавно смотрели и Пропуск Yompix (опыт, уровни, значки) — только в этом браузере (localStorage),
     без входа и без сервера. Сломанное или пустое хранилище — сайт работает как раньше. */
  const ST_KEY = 'yg_pass';
  let me = { xp: 0, seen: [], own: [], wish: [], recent: [], days: [], badges: [], nick: '', f: {} };
  try { const j = JSON.parse(localStorage.getItem(ST_KEY) || 'null'); if (j && typeof j === 'object') me = Object.assign(me, j); } catch (e) { /* приватный режим */ }
  ['seen', 'own', 'wish', 'recent', 'days', 'badges'].forEach((k) => { me[k] = Array.isArray(me[k]) ? me[k].filter((x) => typeof x === 'string') : []; });
  ['seen', 'own', 'wish', 'recent'].forEach((k) => { me[k] = me[k].filter((id) => P(id)); });   // удалённые проекты — не показываем
  if (!me.f || typeof me.f !== 'object') me.f = {};
  me.xp = Math.max(0, +me.xp || 0); me.nick = String(me.nick || '').slice(0, 20);
  const save = () => { try { localStorage.setItem(ST_KEY, JSON.stringify(me)); } catch (e) { /* нет места или запрещено */ } if (typeof pushSoon === 'function') pushSoon(); };
  const lvlOf = (xp) => Math.floor(Math.sqrt(xp / 25)) + 1;
  const xpAt = (l) => 25 * (l - 1) * (l - 1);
  /* значки — пиксельные картинки 7×7 */
  const BADGES = [
    ['first', () => true, '0001000,0011100,1111111,0111110,0011100,0110110,1100011'],
    ['explore', () => me.seen.length >= 5, '0011100,0100010,1001001,1011101,1001001,0100010,0011100'],
    ['player', () => me.own.length >= 1, '0000000,0111110,1101011,1000001,1010101,1111111,0100010'],
    ['collect', () => me.own.length >= 3, '1110111,1010101,1110111,0000000,1110111,1010101,1110111'],
    ['dream', () => me.wish.length >= 3, '0110110,1111111,1111111,1111111,0111110,0011100,0001000'],
    ['modder', () => !!me.f.modder, '1100000,1110000,0111000,0011100,0001110,0000111,0000011'],
    ['patron', () => !!me.f.patron, '0011100,0111110,1101011,1101011,1101011,0111110,0011100'],
    ['dev', () => !!me.f.dev, '1111111,1000001,1011101,1010101,1011101,1000001,1111111'],
    ['regular', () => me.days.length >= 3, '1111111,1000001,1010101,1000001,1011101,1000001,1111111'],
    ['critic', () => !!me.f.critic, '1111111,1000001,1011101,1000001,1011001,1111111,0110000'],
    ['sponsor', () => !!me.f.sponsor, '1010101,1111111,0111110,1101011,0111110,0011100,0001000'],
  ];
  const spr = (rows, c) => '<svg viewBox="0 0 7 7" shape-rendering="crispEdges" aria-hidden="true">' + rows.split(',').map((r, y) => r.split('').map((b, x) => (b === '1' ? '<rect x="' + x + '" y="' + y + '" width="1" height="1"/>' : '')).join('')).join('') + '</svg>';
  /* аватар — симметричный пиксельный узор из ника (у каждого свой) */
  function avatar(seed, gold, eq) {
    let h = 2166136261; for (const ch of String(seed || 'Yompix')) { h ^= ch.charCodeAt(0); h = Math.imul(h, 16777619) >>> 0; }
    let r = '';
    for (let y = 0; y < 5; y++) for (let x = 0; x < 3; x++) if ((h >>> (y * 3 + x)) & 1) { r += '<rect x="' + (x + 1) + '" y="' + (y + 1) + '" width="1" height="1"/>'; if (x < 2) r += '<rect x="' + (5 - x) + '" y="' + (y + 1) + '" width="1" height="1"/>'; }
    return '<svg class="ava' + (gold ? ' gold' : '') + (eq && eq.frame ? ' fr ' + eq.frame : '') + '" viewBox="0 0 7 7" shape-rendering="crispEdges" aria-hidden="true"><rect width="7" height="7" class="ava-bg"/>' + r + '</svg>';
  }
  function gain(n) {
    const l0 = lvlOf(me.xp);
    me.xp += n;
    BADGES.forEach((b) => { if (me.badges.indexOf(b[0]) < 0 && b[1]()) { me.badges.push(b[0]); me.xp += 30; note('★ ' + t('badge_got') + ': ' + t('b_' + b[0])); } });
    const l1 = lvlOf(me.xp);
    if (l1 > l0) note('▲ ' + t('lvl_up') + ' — ' + t('pass_lvl') + ' ' + l1);
    save(); passChip();
    if (!$('#pass') || !$('#pass').contains(document.activeElement)) renderLib();
  }
  function visit() {
    const d = new Date().toISOString().slice(0, 10);
    if (me.days.indexOf(d) < 0) { me.days.push(d); me.days = me.days.slice(-30); gain(10); } else gain(0);
  }
  function see(id) {
    me.recent = [id].concat(me.recent.filter((x) => x !== id)).slice(0, 8);
    if (me.seen.indexOf(id) < 0) { me.seen.push(id); gain(10); } else { save(); renderLib(); }
  }
  function own(id) { if (P(id) && me.own.indexOf(id) < 0) { me.own.unshift(id); libTab = 'mine'; gain(25); } setTimeout(() => nudge(), 1200); }
  const wished = (id) => me.wish.indexOf(id) >= 0;
  const wishBtn = (id) => '<button class="btn btn-o wishbtn' + (wished(id) ? ' on' : '') + '" data-wish="' + id + '" aria-pressed="' + wished(id) + '">' + HEART + '<span>' + esc(t(wished(id) ? 'wish_on' : 'wish_add')) + '</span></button>';
  function toggleWish(id) {
    if (!P(id)) return;
    if (wished(id)) me.wish = me.wish.filter((x) => x !== id); else me.wish.unshift(id);
    const on = wished(id);
    document.querySelectorAll('[data-wish="' + id + '"]').forEach((b) => {
      b.classList.toggle('on', on); b.setAttribute('aria-pressed', on); b.title = t(on ? 'wish_on' : 'wish_add');
      const sp = b.querySelector('span'); if (sp) sp.textContent = t(on ? 'wish_on' : 'wish_add');
      if (on) { b.classList.remove('pop'); void b.offsetWidth; b.classList.add('pop'); }
    });
    if (on && !me.f['w_' + id]) { me.f['w_' + id] = 1; gain(5); } else { save(); renderLib(); }
  }
  const fmtDate = (d) => { try { const x = new Date(d + 'T12:00:00'), o = { day: 'numeric', month: 'short' }; if (x.getFullYear() !== new Date().getFullYear()) o.year = 'numeric'; return new Intl.DateTimeFormat(lang, o).format(x); } catch (e) { return d; } };
  const mini = (p) => '<button class="mini" data-open="' + p.id + '"><span class="mthumb">' + media(p, true) + '</span><span><b' + nl(p) + '>' + esc(T(p.name)) + '</b><small>' + esc(T(p.type)) + '</small></span></button>';
  function sheetExtra(p) {
    const news = NEWS_L.filter((n) => n.id === p.id).slice(0, 3);
    const sim = PROJECTS.filter((x) => !x.preview && speaks(x) && x.id !== p.id && x.cat === p.cat).concat(PROJECTS.filter((x) => !x.preview && speaks(x) && x.id !== p.id && x.cat !== p.cat)).slice(0, 3);
    return '<div class="sh-extra">' +
      (news.length ? '<div><h4>' + t('sh_news') + '</h4>' + news.map((n) => '<p class="upd-row"><time>' + esc(fmtDate(n.d)) + '</time>' + esc(T(n.t)) + '</p>').join('') + '</div>' : '') +
      '<div><h4>' + t('sh_more') + '</h4><div class="minis">' + sim.map(mini).join('') + '</div>' +
      (p.ugc ? '' : '<a class="devcard" href="' + SUPPORT.channel + '" target="_blank" rel="noopener"><span class="mark">Y</span><span><small>' + esc(t('dev')) + '</small><b lang="en">Yompix Games</b><em>' + esc(t('studio_d').replace('%n', PROJECTS.length)) + '</em></span><span class="go">Telegram →</span></a>') + '</div></div>';
  }
  function renderWs() {
    const g = $('#wsgrid'); if (!g) return;
    g.innerHTML = PROJECTS.filter((p) => p.cat === 'mods' && !p.preview && (allLangs || speaks(p))).map((p) => tile(p)).join('') + subTile();
  }
  function renderNews() {
    const el = $('#newslist'); if (!el) return;
    el.innerHTML = NEWS_L.map((n) => { const p = n.id && P(n.id);
      return '<article class="nitem reveal"' + (p ? ' data-open="' + p.id + '" tabindex="0"' : '') + '><div class="nthumb">' + (p ? media(p, true) : '<span class="mark big">Y</span>') + '</div>' +
        '<div class="ntext"><div class="nmeta"><time>' + esc(fmtDate(n.d)) + '</time><b' + (p ? nl(p) : '') + '>' + esc(p ? T(p.name) : t('site_news')) + '</b></div><p>' + esc(T(n.t)) + '</p></div>' +
        (p ? '<span class="go">' + esc(t('open')) + ' →</span>' : '') + '</article>'; }).join('');
  }
  let libTab = me.own.length ? 'mine' : me.wish.length ? 'wish' : 'recent';
  function renderLib() {
    const box = $('#pass'); if (!box) return;
    const l = lvlOf(me.xp), a = xpAt(l), b = xpAt(l + 1), pct = Math.round(((me.xp - a) / (b - a)) * 100);
    box.classList.toggle('gold', sup > 0);
    [...box.classList].filter((c) => c.indexOf('bg-') === 0).forEach((c) => box.classList.remove(c));
    if (wal.equip.bg) box.classList.add('bg-' + wal.equip.bg);
    box.innerHTML = '<div class="pass-top"><span class="ava-w">' + avatar(me.nick, sup > 0, wal.equip) + petOf(wal.equip) + '</span><div><div class="kicker">' + esc(t('pass_title')) + '</div>' +
      '<label class="nick"><span class="sr">' + esc(t('pass_name')) + '</span><input id="nick"' + (nickCls(wal.equip) ? ' class="' + nickCls(wal.equip) + '"' : '') + ' maxlength="20" autocomplete="off" spellcheck="false" placeholder="' + esc(t('pass_name')) + '" value="' + esc(me.nick) + '"></label>' + titleOf(wal.equip) + '<p class="nick-msg" id="nickmsg" role="status"' + (nickText() ? '' : ' hidden') + '>' + nickHtml() + '</p><p class="sx-small nick-one">' + esc(t('nick_one')) + '</p></div>' +
      '<div class="lvl"><small>' + esc(t('pass_lvl')) + '</small><b>' + l + '</b></div></div>' +
      '<div class="xpbar" role="progressbar" aria-valuemin="0" aria-valuemax="100" aria-valuenow="' + pct + '"><i style="width:' + pct + '%"></i><span>' + esc(t('pass_xp')) + ' ' + me.xp + ' / ' + b + '</span></div>' +
      '<div class="badges">' + BADGES.map((x) => { const on = me.badges.indexOf(x[0]) >= 0;
        return '<div class="bdg' + (on ? ' on' : '') + '" title="' + esc(t('b_' + x[0] + '_d')) + '">' + spr(x[2]) + '<b>' + esc(t('b_' + x[0])) + '</b><small>' + esc(t('b_' + x[0] + '_d')) + '</small></div>'; }).join('') + '</div>' +
      (cloud === 'ok' ? '' : '<p class="pass-hint">' + esc(t('pass_hint')) + '</p>') + '<p class="syncline" id="syncline"></p>' +
      (SUPPORT.api ? '<button class="btn btn-o" type="button" data-myprof>👥 ' + esc(t('pass_social')) + '</button> ' : '') +
      (sup > 0 ? '<p class="sup-you">' + esc(t('sup_you')) + '</p>' : '<button class="btn btn-o sup-be" type="button" data-sponsor>' + esc(t('sup_be')) + '</button>') +
      '<div class="login-box">' + (wal.tg || wal.mail || wal.google ? (wal.tg ? '<p class="lg-on">✓ ' + esc(t('lg_on')) + '</p>' : '') + (wal.mail ? '<p class="lg-on">✓ ' + esc(t('lg_mail_on').replace('%e', wal.mail)) + '</p>' : '') + (wal.google ? '<p class="lg-on">✓ ' + esc(t('lg_google_on').replace('%e', wal.google)) + '</p>' : '') +
          '<div class="lg-acts">' + (!wal.google && googleId ? '<button class="btn btn-o" type="button" data-login>G ' + esc(t('lg_add_google')) + '</button>' : '') + (!wal.mail && !wal.google && mailOn ? '<button class="btn btn-o" type="button" data-mailadd>✉ ' + esc(t('lg_add_mail')) + '</button>' : '') + (!wal.tg ? '<button class="btn btn-o" type="button" data-sponsor>✈ ' + esc(t('pb_link_tg')) + '</button>' : '') + '<button class="btn btn-o" type="button" data-logout>' + esc(t('lg_out')) + '</button></div>' :
        '<p class="pass-hint">' + esc(t(mailOn || googleId ? 'lg_why3' : 'lg_why')) + '</p><button class="btn btn-w" type="button" data-login>' + esc(t('lg_in')) + '</button>') + '</div>' +
      '';
    syncLine(); renderWallet();
    const n = $('#nick');
    n.addEventListener('blur', () => { if (n.value !== me.nick) n.value = me.nick; });   // сервер не принял — в поле снова настоящий ник
    n.addEventListener('input', () => { const av = box.querySelector('.pass-top .ava'); if (av) av.outerHTML = avatar(n.value, sup > 0, wal.equip); });   // 16 дек: превью сразу, а ник уходит на сервер, когда допечатан
    n.addEventListener('change', () => { setMyNick(n.value); });
    n.addEventListener('keydown', (e) => { if (e.key === 'Enter') { e.preventDefault(); n.blur(); } });
    const tabs = [['mine', 'lib_mine', me.own], ['wish', 'lib_wish', me.wish], ['recent', 'lib_recent', me.recent]];
    $('#libtabs').innerHTML = tabs.map((x) => '<button class="' + (x[0] === libTab ? 'on' : '') + '" data-libtab="' + x[0] + '">' + esc(t(x[1])) + ' <small>' + x[2].length + '</small></button>').join('');
    const list = tabs.filter((x) => x[0] === libTab)[0][2].map(P).filter(Boolean);
    $('#libgrid').innerHTML = list.length ? '<div class="minis lib-list">' + list.map(mini).join('') + '</div>' :
      '<p class="lib-empty">' + esc(t(libTab === 'wish' ? 'wish_empty' : 'lib_empty')) + '</p>';
  }
  function passChip() {
    const c = $('#passchip'); if (!c) return;
    c.innerHTML = avatar(me.nick, sup > 0, wal.equip) + '<b>LV ' + lvlOf(me.xp) + '</b>' + (acct ? '<span class="wbal">⭐ ' + wal.bal + '</span>' : '');
    const lc = $('#loginchip'); if (lc) { lc.hidden = !!(wal.tg || wal.mail || wal.google) || !API; lc.textContent = t('lg_in'); }
    c.title = t('pass_title'); c.setAttribute('aria-label', t('pass_title') + ' — ' + t('pass_lvl') + ' ' + lvlOf(me.xp));
  }

  /* ---------- 6 дек: профиль на сервере, отзывы, спонсорство (server/site.js в office-dreams) ----------
     Аккаунт создаётся при первом действии (желаемое, ник, открыл проект…), ключ — только в этом браузере и в «коде переноса».
     Нет связи — всё работает по-старому, профиль досохранится позже. */
  const API = SUPPORT.api || '';
  let acct = null;
  try { const a = JSON.parse(localStorage.getItem('yg_acc') || 'null'); if (a && /^[A-Za-z0-9_-]{12}$/.test(a.id) && a.key) acct = a; } catch (e) {}
  let cloud = acct ? 'wait' : 'local';   // ok | off | wait | local
  let sup = 0;
  /* 6 дек: кошелёк как в Steam — баланс в звёздах Telegram, предметы профиля. Цены и список — на сервере (SHOP в server/site.js), здесь — для показа. */
  // 5 дек: шесть мест, редкость (c r e l), сезонные — только до даты (купленное остаётся)
  const WIN = '2027-01-15';
  const SHOP = { f_neon: ['frame', 50, 'c'], f_fire: ['frame', 100, 'r'], f_ice: ['frame', 100, 'r'], f_rainbow: ['frame', 150, 'e'], f_gold: ['frame', 250, 'e'], f_glitch: ['frame', 200, 'e'], f_void: ['frame', 400, 'l'], f_snow: ['frame', 120, 'r', WIN],
    b_city: ['bg', 75, 'c'], b_stars: ['bg', 75, 'c'], b_matrix: ['bg', 75, 'c'], b_aurora: ['bg', 150, 'r'], b_lava: ['bg', 150, 'r'], b_synth: ['bg', 200, 'e'], b_void: ['bg', 400, 'l'], b_snow: ['bg', 120, 'r', WIN],
    c_pink: ['color', 30, 'c'], c_cyan: ['color', 30, 'c'], c_lime: ['color', 30, 'c'], c_violet: ['color', 30, 'c'], c_gold: ['color', 60, 'r'],
    x_glow: ['fx', 80, 'r'], x_rainbow: ['fx', 200, 'e'], x_glitch: ['fx', 250, 'e'], x_fire: ['fx', 300, 'l'],
    t_night: ['title', 60, 'c'], t_indie: ['title', 60, 'c'], t_hunter: ['title', 100, 'r'], t_legend: ['title', 500, 'l'], t_frost: ['title', 100, 'r', WIN],
    p_cat: ['pet', 120, 'r'], p_ghost: ['pet', 120, 'r'], p_bat: ['pet', 120, 'r'], p_skull: ['pet', 200, 'e'], p_dragon: ['pet', 500, 'l'], p_tree: ['pet', 150, 'r', WIN] };
  const onSale = (k) => !SHOP[k][3] || Date.now() < Date.parse(SHOP[k][3] + 'T23:59:59Z');
  const PETS = { p_cat: ['1000001,1100011,1111111,1101011,1111111,0111110,0100010', '#ffb347'], p_ghost: ['0111110,1111111,1011011,1111111,1111111,1111111,1010101', '#e8f0ff'],
    p_bat: ['0000000,1000001,1101011,1111111,0111110,0010100,0000000', '#a77bff'], p_skull: ['0111110,1111111,1001001,1111111,0110110,0111110,0101010', '#f0eee6'],
    p_dragon: ['1100000,0111000,0111111,1111101,1111110,0011000,0110000', '#4fe08f'], p_tree: ['0001000,0011100,0111110,0011100,0111110,1111111,0001000', '#3fcf6a'] };
  const petOf = (eq) => (eq && PETS[eq.pet] ? '<span class="pet ' + eq.pet + '" style="--pc:' + PETS[eq.pet][1] + '" title="' + esc(t('i_' + eq.pet)) + '">' + spr(PETS[eq.pet][0]) + '</span>' : '');
  const titleOf = (eq) => (eq && SHOP[eq.title] ? '<span class="ptitle r-' + SHOP[eq.title][2] + '">' + esc(t('i_' + eq.title)) + '</span>' : '');
  const nickCls = (eq) => [eq && eq.color ? 'nc-' + eq.color : '', eq && eq.fx ? 'fx-' + eq.fx : ''].filter(Boolean).join(' ');
  let wal = { bal: 0, items: [], equip: {}, tg: false };
  try { const w = JSON.parse(localStorage.getItem('yg_wal') || 'null'); if (acct && w && typeof w.bal === 'number' && w.equip) wal = w; } catch (e) {}
  function setWal(j) {
    setSup(j.sup);
    if (typeof j.bal !== 'number') return;
    wal = { bal: j.bal, items: Array.isArray(j.items) ? j.items : [], equip: j.equip && typeof j.equip === 'object' ? j.equip : {}, tg: !!j.tg, mail: typeof j.mail === 'string' ? j.mail : wal.mail || '', google: typeof j.google === 'string' ? j.google : wal.google || '' };
    try { localStorage.setItem('yg_wal', JSON.stringify(wal)); } catch (e) {}
    passChip(); renderLib();
  }
  function renderWallet() {
    const el = $('#wallet'); if (!el) return;
    const card = (k) => {
      const slot = SHOP[k][0], price = SHOP[k][1], have = wal.items.indexOf(k) >= 0, on = wal.equip[slot] === k;
      const nk = esc(me.nick || 'Yompix');
      const prev = slot === 'frame' ? avatar(me.nick, false, { frame: k }) : slot === 'bg' ? '<span class="wal-bgp bg-' + k + '"></span>' : slot === 'color' ? '<span class="wal-nick nc-' + k + '">' + nk + '</span>' :
        slot === 'fx' ? '<span class="wal-nick fx-' + k + '" data-n="' + nk + '">' + nk + '</span>' : slot === 'title' ? titleOf({ title: k }) : '<span class="wal-pet">' + petOf({ pet: k }) + '</span>';
      const btn = on ? '<button class="btn btn-o" type="button" data-wear="' + slot + '" data-item="">' + esc(t('w_off')) + '</button>' :
        have ? '<button class="btn btn-w" type="button" data-wear="' + slot + '" data-item="' + k + '">' + esc(t('w_wear')) + '</button>' :
        '<button class="btn btn-w" type="button" data-buy="' + k + '">' + esc(t('w_buy')) + ' · ⭐ ' + price + '</button>';
      const r = SHOP[k][2], until = SHOP[k][3];
      return '<div class="wal-it r-' + r + (on ? ' on' : '') + '"><i class="rar r-' + r + '">' + esc(t('rar_' + r)) + '</i><div class="wal-prev">' + prev + '</div><b>' + esc(t('i_' + k)) + '</b><small>' + (on ? '✓ ' + esc(t('w_on')) : have ? '✓' : '⭐ ' + price) + '</small>' +
        (until && !have ? '<small class="season">❄ ' + esc(t('w_until').replace('%d', fmtDate(until))) + '</small>' : '') + btn + '</div>';
    };
    el.innerHTML = '<div class="wal-head"><div><div class="kicker">' + esc(t('w_title')) + '</div><div class="wal-bal"><small>' + esc(t('w_bal')) + '</small><b>⭐ ' + wal.bal + '</b></div></div>' +
      '<div class="wal-act"><button class="btn btn-w" type="button" data-topup>+ ' + esc(t('w_top')) + '</button><button class="btn btn-o" type="button" data-walref>↻ ' + esc(t('w_refresh')) + '</button></div></div>' +
      '<p class="wal-note">' + esc(t('w_note')) + '</p><p class="pass-hint" id="walmsg" role="status"></p>' +
      '<h3 class="wal-shop">' + esc(t('w_shop')) + '</h3><p class="pass-hint">' + esc(t('w_seen')) + '</p>' +
      [['frame', 'w_frames'], ['bg', 'w_bgs'], ['color', 'w_colors'], ['fx', 'w_fx'], ['title', 'w_titles'], ['pet', 'w_pets']].map((g) => '<div class="wal-g"><h4>' + esc(t(g[1])) + '</h4><div class="wal-items">' +
        Object.keys(SHOP).filter((k) => SHOP[k][0] === g[0] && (onSale(k) || wal.items.indexOf(k) >= 0)).map(card).join('') + '</div></div>').join('');
  }
  const walMsg = (k) => { const m = $('#walmsg'); if (m) { m.textContent = k; m.classList.add('warn'); } };
  async function buy(k, b) {
    if (!SHOP[k]) return;
    if (!b.dataset.sure) {   // как в Steam — подтверждение: второе нажатие
      b.dataset.sure = '1'; b.textContent = t('w_sure').replace('%n', SHOP[k][1]); b.classList.add('sure');
      clearTimeout(b._t); b._t = setTimeout(() => { if (b.isConnected) renderWallet(); }, 4000); return;
    }
    clearTimeout(b._t); b.disabled = true;
    try {
      await ensureAcct();
      const j = await api('buy', 'POST', { item: k });
      if (j.err === 'link') { renderWallet(); return walMsg(t('w_link')); }
      if (j.err === 'money') { setWal(j); return walMsg(t('w_money')); }
      if (j.err === 'gone') { setWal(j); return walMsg(t('w_gone')); }
      if (!j.ok) throw new Error(j.err || 'buy');
      setWal(j); note('✓ ' + t('w_got') + ': ' + t('i_' + k));
    } catch (e) { renderWallet(); walMsg(t('rev_err')); }
  }
  async function wear(slot, item, b) {
    b.disabled = true;
    try { const j = await api('equip', 'POST', { slot, item: item || null }); if (!j.ok) throw new Error('eq'); setWal(j); }
    catch (e) { renderWallet(); walMsg(t('rev_err')); }
  }
  // вернулся из Telegram после пополнения — подтянуть баланс (не чаще раза в 5 с)
  let pulledAt = 0;
  document.addEventListener('visibilitychange', () => { if (!document.hidden && acct && Date.now() - pulledAt > 5000) { pulledAt = Date.now(); pull(); } });
  const setAcct = (a) => { acct = a; try { localStorage.setItem('yg_acc', JSON.stringify(a)); } catch (e) {} };
  async function api(path, method, body, key) {
    if (!API || !window.fetch) throw new Error('noapi');
    const ctl = window.AbortController ? new AbortController() : null, tm = ctl && setTimeout(() => ctl.abort(), 12000);
    const k = key || acct, h = { 'content-type': 'application/json' };
    if (k) h.authorization = 'Bearer ' + k.id + '.' + k.key;
    try {
      const r = await fetch(API + path, { method: method || 'GET', headers: h, body: body ? JSON.stringify(body) : undefined, signal: ctl ? ctl.signal : undefined });
      const j = await r.json().catch(() => ({})); j._st = r.status; return j;
    } finally { if (tm) clearTimeout(tm); }
  }
  const uniq = (a, b, n) => [...new Set((a || []).concat(b || []))].filter((id) => P(id) || /^u-[a-z0-9]{8}$/.test(id)).slice(0, n || 60);   // игры авторов могут ещё не загрузиться
  /* 16 дек: ник у каждого свой — сервер может не принять новый (занят, похож на администрацию, набор букв, грубое слово)
     или попросить сменить старый (его раньше взял другой человек). Тогда здесь — понятная причина, а ник остаётся прежним. */
  let nickMsg = '', nickNeed = null, nickSug = '';
  function nickText() {
    if (nickMsg === 'taken' && nickSug) return t('nick_taken_sug');
    if (nickMsg) return t({ taken: 'nick_taken', bad: 'e_nick_bad', junk: 'nick_junk', rude: 'nick_rude', short: 'sx_nick_need', often: 'nick_often' }[nickMsg] || 'e_nick_bad');
    if (nickNeed && !me.nick) return t(nickNeed.why === 'rude' ? 'nick_need_r' : 'nick_need_t').replace('%n', nickNeed.old || '');
    return '';
  }
  // 16 дек: один ник на всё (пропуск, «Друзья», отзывы); занят — сервер сразу предлагает свободный похожий
  const nickHtml = () => esc(nickText()) + (nickMsg === 'taken' && nickSug ? ' <button type="button" class="nick-sug" data-nicksug>' + esc(t('nick_take')) + ' ' + esc(nickSug) + '</button>' : '');
  function paintNickMsg() { document.querySelectorAll('#nickmsg, .sx-nickmsg').forEach((m) => { m.innerHTML = nickHtml(); m.hidden = !nickText(); }); }
  function setMyNick(v) {
    const n = String(v || '').trim().slice(0, 20); if (n === me.nick) return;
    me.nick = n; nickMsg = ''; nickSug = ''; save(); passChip(); paintNickMsg();
  }
  function nickFrom(j) {   // ответ сервера: его ник — главный (одинаково на всех устройствах)
    if (!j || typeof j.nick !== 'string') return;
    nickMsg = j.nickErr || ''; nickNeed = j.nickNeed || null; nickSug = j.nickSug || '';
    const typing = document.activeElement && document.activeElement.id === 'nick';
    if (j.nick !== me.nick && (nickMsg || !typing)) { me.nick = j.nick; save(); if (!typing) { const n = $('#nick'); if (n) n.value = me.nick; } }
    paintNickMsg();
    passChip();
  }
  function merge(d) {
    if (!d || typeof d !== 'object') return;
    me.xp = Math.max(me.xp, +d.xp || 0);
    ['seen', 'own', 'wish'].forEach((k) => { me[k] = uniq(me[k], d[k]); });
    me.recent = uniq(me.recent, d.recent, 8);
    me.days = [...new Set(me.days.concat(d.days || []))].sort().slice(-30);
    me.badges = [...new Set(me.badges.concat(d.badges || []))];
    me.f = Object.assign({}, d.f || {}, me.f);
    if (!me.nick && d.nick) me.nick = d.nick;
  }
  const active = () => me.wish.length || me.own.length || me.seen.length || me.nick;
  let pushT = 0, creating = null;
  function pushSoon(ms) { if (!API) return; clearTimeout(pushT); pushT = setTimeout(push, ms === undefined ? 1500 : ms); }
  async function ensureAcct() {
    if (acct) return acct;
    if (!creating) creating = api('acc', 'POST', { data: me }).then((j) => { if (!j.ok) throw new Error(j.err || 'acc'); setAcct({ id: j.id, key: j.key }); cloud = 'ok'; nickFrom({ nick: (j.data && j.data.nick) || '', nickErr: j.nickErr, nickSug: j.nickSug }); return acct; }).finally(() => { creating = null; });
    return creating;
  }
  async function push() {
    if (!acct && !active()) return;
    try {
      if (!acct) { await ensureAcct(); }
      else { const j = await api('me', 'PUT', { data: me }); if (j._st === 401) { acct = null; wal = { bal: 0, items: [], equip: {}, tg: false }; try { localStorage.removeItem('yg_acc'); localStorage.removeItem('yg_wal'); } catch (e) {} return pushSoon(0); } if (!j.ok) throw new Error('put'); setWal(j); nickFrom(j); }
      cloud = 'ok';
    } catch (e) { cloud = 'off'; pushSoon(30000); }
    syncLine();
  }
  function setSup(n) {
    n = +n || 0; if (n === sup) return; sup = n;
    if (sup > 0 && !me.f.sponsor) { me.f.sponsor = 1; gain(50); }
    passChip(); renderLib(); renderSupX();
  }
  async function pull() {
    if (!acct) return;
    try {
      const j = await api('me');
      if (j._st === 401) { acct = null; wal = { bal: 0, items: [], equip: {}, tg: false }; try { localStorage.removeItem('yg_acc'); localStorage.removeItem('yg_wal'); } catch (e) {} cloud = 'local'; pushSoon(0); return; }
      if (!j.ok) throw new Error('get');
      merge(j.data); cloud = 'ok'; save(); setWal(j); nickFrom(j); renderLib(); passChip(); pushSoon(500);
      if (view === 'publish' && !pb.edit && !pb.dev && !$('#dvform')) renderPublish();
    } catch (e) { cloud = 'off'; pushSoon(30000); }
    syncLine();
  }
  function syncLine() {
    const el = $('#syncline'); if (!el) return;
    el.className = 'syncline ' + cloud;
    el.textContent = cloud === 'ok' ? '☁ ' + t('sync_on') : cloud === 'off' ? '⚠ ' + t('sync_off') : '';
  }
  /* 5 дек (владелец: «способы авторизации как в Стиме, но чтоб у нас удобнее»): вход без паролей.
     1) «Войти через Telegram» — бот спрашивает «Войти?», кнопка — и профиль этого Telegram открыт здесь.
     2) QR — навести камеру телефона: там, где профиль уже открыт, нажать «Войти»; если нет — откроется тот же Telegram.
     Устройство получает свой ключ; что накопилось здесь без входа (желаемое, опыт, значки), добавляется в профиль. */
  const BOT = String(SUPPORT.stars || '').replace(/\?.*$/, '');
  let lg = null;   // { token, at, timer }
  /* 5 дек: вход по почте и паролю (код из письма). Показываем, только если сервер умеет слать письма. */
  var mailOn = false, mailCode = false, googleId = '', ml = { step: 'in', email: '', pass: '' };
  async function checkMail() { try { const j = await api('mail'); mailOn = !!(j && j.on); mailCode = !!(j && j.code); googleId = j && typeof j.google === 'string' && /^[\w.-]+\.apps\.googleusercontent\.com$/.test(j.google) ? j.google : ''; } catch (e) { mailOn = false; } if (mailOn || googleId) renderLib(); }
  /* «Войти через Google»: кнопка Google Identity Services, токен проверяет сервер */
  let gsiP = null;
  const loadGsi = () => gsiP || (gsiP = new Promise((ok, no) => { const sc = document.createElement('script'); sc.src = 'https://accounts.google.com/gsi/client'; sc.async = true; sc.onload = ok; sc.onerror = () => { gsiP = null; no(new Error('gsi')); }; document.head.appendChild(sc); }));
  function googleBtn() {
    const el = $('#lggo'); if (!el || !googleId) return;
    loadGsi().then(() => {
      const G = window.google && window.google.accounts && window.google.accounts.id; const el2 = $('#lggo'); if (!G || !el2) return;
      G.initialize({ client_id: googleId, callback: googleDone, ux_mode: 'popup', locale: lang });
      el2.innerHTML = ''; G.renderButton(el2, { theme: 'filled_black', size: 'large', text: 'continue_with', shape: 'rectangular', width: Math.min(400, Math.max(220, el2.clientWidth || 300)), locale: lang });
    }).catch(() => { const st = $('#ggst'); if (st) st.textContent = t('lg_e_google'); });
  }
  async function googleDone(resp) {
    const st = $('#ggst'); if (st) st.textContent = t('rev_load');
    let j = null; try { j = await api('google', 'POST', { credential: resp && resp.credential, data: me }); } catch (e) { if (st) st.textContent = t('lg_err'); return; }
    if (j && j.ok && j.id && j.key) return finishLogin({ id: j.id, key: j.key }, j.data);
    if (st) st.textContent = t(j && j._st === 429 ? 'lg_e_slow' : 'lg_e_google');
  }
  function mailForm() {
    const st = ml.step;
    if (st === 'code') return '<div class="lg-mail" id="lgmail"><b class="lg-h">' + esc(t('lg_code_t')) + '</b><p class="pass-hint">' + esc(t('lg_code_d').replace('%e', ml.email)) + '</p>' +
      '<input id="mlcode" inputmode="numeric" autocomplete="one-time-code" maxlength="6" placeholder="000000">' +
      '<div class="lg-acts"><button class="btn btn-w" type="button" data-mlgo="code">' + esc(t('lg_code_ok')) + '</button><button class="btn btn-o" type="button" data-mlgo="again">' + esc(t('lg_code_again')) + '</button><button type="button" class="linkbtn" data-mlstep="in">' + esc(t('lg_back')) + '</button></div><p class="lg-st" id="mlst" role="status"></p></div>';
    const reset = st === 'reset', reg = st === 'reg';
    return '<div class="lg-mail" id="lgmail"><b class="lg-h">✉ ' + esc(t(reset ? 'lg_forgot' : reg ? (wal.tg ? 'lg_add_mail' : 'lg_mail_reg') : 'lg_or_mail')) + '</b>' +
      '<input id="mlemail" type="email" autocomplete="email" maxlength="254" placeholder="' + esc(t('lg_mail')) + '" value="' + esc(ml.email) + '">' +
      '<div class="lg-pw"><input id="mlpass" type="password" autocomplete="' + (reg || reset ? 'new-password' : 'current-password') + '" maxlength="128" placeholder="' + esc(t(reset ? 'lg_new_pass' : 'lg_pass')) + '"><button type="button" class="linkbtn" data-mleye aria-label="' + esc(t('lg_show')) + '">👁</button></div>' +
      '<div class="lg-acts"><button class="btn btn-w" type="button" data-mlgo="' + st + '">' + esc(t(reset ? 'lg_reset_go' : reg ? 'lg_mail_reg' : 'lg_mail_in')) + '</button>' +
      (st === 'in' ? '<button class="btn btn-o" type="button" data-mlstep="reg">' + esc(t('lg_mail_reg')) + '</button>' + (mailCode ? '<button type="button" class="linkbtn" data-mlstep="reset">' + esc(t('lg_forgot')) + '</button>' : '') : '<button type="button" class="linkbtn" data-mlstep="in">' + esc(t('lg_back')) + '</button>') + '</div>' +
      (reg ? '<p class="pass-hint">' + esc(t('lg_mail_note')) + '</p>' : '') + (st === 'in' && !mailCode ? '<p class="pass-hint">' + esc(t('lg_nocode')) + '</p>' : '') + '<p class="lg-st" id="mlst" role="status"></p></div>';
  }
  function mailStep(st) { ml.step = st; const b = $('#lgmail'); if (b) { b.outerHTML = mailForm(); const f = $(st === 'code' ? '#mlcode' : ml.email ? '#mlpass' : '#mlemail'); if (f) f.focus(); } }
  const mlMsg = (k, n) => { const m = $('#mlst'); if (m) m.textContent = t(k).replace('%n', n == null ? '' : n); };
  async function mailGo(act) {
    if (act !== 'code' && act !== 'again') { const e = $('#mlemail'), p = $('#mlpass'); ml.email = (e ? e.value : '').trim(); ml.pass = p ? p.value : ''; }
    if (act !== 'code' && !/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(ml.email)) return mlMsg('lg_e_email');
    if (act !== 'code' && ml.pass.length < 8) return mlMsg(act === 'in' ? 'lg_e_wrong' : 'lg_e_pass');
    const kind = act === 'again' ? ml.kind : act;
    mlMsg('rev_load');
    let j = null;
    try {
      if (act === 'in') j = await api('mail/login', 'POST', { email: ml.email, pass: ml.pass });
      else if (act === 'code') j = await api('mail/code', 'POST', { email: ml.email, code: ($('#mlcode') || {}).value || '', data: me });
      else j = await api('mail/' + kind, 'POST', { email: ml.email, pass: ml.pass, lang, data: me }, kind === 'reg' ? acct : null);
    } catch (e) { return mlMsg('lg_err'); }
    if (j._st === 429) return mlMsg('lg_e_slow');
    if (!j.ok && j.err === 'email' && j.why) return mlMsg({ temp: 'lg_e_temp', junk: 'lg_e_junk', nomx: 'lg_e_nomx' }[j.why] || 'lg_e_email');
    if (!j.ok) return mlMsg({ email: 'lg_e_email', pass: 'lg_e_pass', wrong: 'lg_e_wrong', taken: 'lg_e_taken', code: 'lg_e_code', gone: 'lg_e_gone', send: 'lg_e_send', has: 'lg_e_has', off: 'lg_err', nosend: 'lg_nocode' }[j.err] || 'lg_err', j.left);
    if (j.id && j.key) { ml = { step: 'in', email: '', pass: '' }; return finishLogin({ id: j.id, key: j.key }, j.data); }
    ml.kind = kind; mailStep('code'); if (act === 'again') mlMsg('lg_sent');
  }
  const loadQR = () => (window.qrcode ? Promise.resolve() : new Promise((res, rej) => { const sc = document.createElement('script'); sc.src = 'qrcode.js?v=1'; sc.onload = res; sc.onerror = rej; document.head.appendChild(sc); }));
  function stopLogin() { if (lg) clearTimeout(lg.timer); lg = null; }
  async function openLogin() {
    stopLogin();
    const card = $('#sheetcard');
    card.innerHTML = '<button class="sheet-x" data-close aria-label="' + t('close') + '">×</button><div class="sheet-body lg-sheet"><div class="kicker">YOMP</div><h2>' + esc(t('lg_t')) + '</h2><p>' + esc(t(mailOn || googleId ? 'lg_d3' : 'lg_d')) + '</p>' +
      (googleId ? '<div class="lg-google"><div id="lggo" class="lg-gbtn"></div><p class="lg-st" id="ggst" role="status"></p></div>' : '') + (mailOn ? mailForm() : '') +
      '<div class="lg-cols"><div><a class="btn btn-w lg-tg" id="lgtg" target="_blank" rel="noopener" href="' + esc(BOT) + '" aria-disabled="true">✈ ' + esc(t('lg_in_tg')) + '</a><p class="pass-hint">' + esc(t('lg_tg_d')) + '</p></div>' +
      '<div class="lg-qrbox"><div class="lg-qr" id="lgqr"><span class="pass-hint">' + esc(t('rev_load')) + '</span></div><p class="pass-hint">' + esc(t('lg_qr_d')) + '</p></div></div>' +
      '<p class="lg-st" id="lgst" role="status">' + esc(t('rev_load')) + '</p></div>';
    $('#sheet').hidden = false; document.body.classList.add('lock');
    googleBtn();
    let j = null;
    try { j = await api('login', 'POST', {}); } catch (e) { j = null; }
    if (!j || !j.ok) { const st = $('#lgst'); if (st) st.innerHTML = esc(t('lg_err')) + ' <button type="button" class="linkbtn" data-login>' + esc(t('lg_again')) + '</button>'; return; }
    lg = { token: j.token, at: Date.now(), timer: 0 };
    const tgUrl = BOT + '?start=login_' + j.token, qrUrl = location.origin + location.pathname + '?login=' + j.token;
    const a = $('#lgtg'); if (a) { a.href = tgUrl; a.removeAttribute('aria-disabled'); }
    const st = $('#lgst'); if (st) st.textContent = '';
    loadQR().then(() => { const q = window.qrcode(0, 'M'); q.addData(qrUrl); q.make(); const box = $('#lgqr'); if (box) box.innerHTML = q.createSvgTag(4, 2); }).catch(() => { const box = $('#lgqr'); if (box) box.innerHTML = '<span class="pass-hint">' + esc(t('lg_err')) + '</span>'; });
    pollLogin();
  }
  async function pollLogin() {
    if (!lg || $('#sheet').hidden) return stopLogin();
    const tok = lg.token;
    if (!document.hidden) {
      try {
        const j = await api('login/' + tok);
        if (!lg || lg.token !== tok) return;
        if (j.ok && j.state === 'done') return finishLogin({ id: j.id, key: j.key }, j.data);
        if (!j.ok) { const st = $('#lgst'); if (st) st.innerHTML = esc(t('lg_old')) + ' <button type="button" class="linkbtn" data-login>' + esc(t('lg_again')) + '</button>'; stopLogin(); return; }
      } catch (e) { /* нет связи — пробуем дальше */ }
    }
    if (lg) lg.timer = setTimeout(pollLogin, 2000);
  }
  async function finishLogin(k, data) {
    stopLogin();
    setAcct(k); merge(data); cloud = 'ok'; save();
    try { localStorage.removeItem('yg_wal'); } catch (e) {}
    await pull();
    closeSheet(); renderLib(); passChip(); note('✓ ' + t('lg_ok'));
    if (view === 'publish') loadMine();
  }
  // телефон открыл QR с другого устройства (?login=…)
  async function confirmLogin(tok) {
    try { history.replaceState(null, '', location.pathname + location.hash); } catch (e) {}
    const card = $('#sheetcard');
    card.innerHTML = '<button class="sheet-x" data-close aria-label="' + t('close') + '">×</button><div class="sheet-body lg-sheet"><div class="kicker">YOMP</div><h2>' + esc(t('lg_pc_t')) + '</h2><p>' + esc(t('lg_pc_d')) + '</p>' +
      '<div class="lg-acts">' + (acct ? '<button class="btn btn-w" type="button" data-lgok="' + esc(tok) + '">✓ ' + esc(t('lg_pc_ok')) + '</button>' : '') +
      '<a class="btn ' + (acct ? 'btn-o' : 'btn-w') + '" target="_blank" rel="noopener" href="' + esc(BOT + '?start=login_' + tok) + '">✈ ' + esc(t('lg_in_tg')) + '</a><button class="btn btn-o" type="button" data-close>' + esc(t('later')) + '</button></div><p class="lg-st" id="lgst" role="status"></p></div>';
    $('#sheet').hidden = false; document.body.classList.add('lock');
  }
  async function lgOk(tok, b) {
    b.disabled = true;
    const st = $('#lgst');
    try { const j = await api('login/' + tok + '/ok', 'POST', {}); if (!j.ok) throw new Error(j.err || 'x'); if (st) st.textContent = '✓ ' + t('lg_pc_done'); b.remove(); }
    catch (e) { b.disabled = false; if (st) st.textContent = t(e.message === 'gone' || e.message === 'used' ? 'lg_old' : 'rev_err'); }
  }
  function logout(b) {
    if (!b.dataset.sure) { b.dataset.sure = '1'; b.textContent = t('lg_out_sure'); b.classList.add('sure'); setTimeout(() => { if (b.isConnected) { delete b.dataset.sure; b.textContent = t('lg_out'); b.classList.remove('sure'); } }, 4000); return; }
    try { ['yg_acc', 'yg_wal', ST_KEY].forEach((k) => localStorage.removeItem(k)); } catch (e) {}
    location.href = location.pathname;
  }
  // «Стать спонсором»: бот привязывает Telegram к профилю (?start=games_<id>), звёзды дают рамку и значок
  async function becomeSponsor() {
    const base = String(SUPPORT.stars || '').replace(/start=games.*$/, 'start=games');
    if (!base) return;
    const w = window.open('', '_blank');
    let url = base;
    try { await ensureAcct(); url = base + '_' + acct.id; } catch (e) { /* без связи — обычные донаты */ }
    me.f.patron = 1; gain(15);
    if (w) w.location.href = url; else location.href = url;
  }
  function renderSupX() {
    const el = $('#supx'); if (!el) return;
    const goal = +SUPPORT.goalStars || 0, m = sponsors && typeof sponsors.month === 'number' ? sponsors.month : null;
    const pct = goal && m !== null ? Math.min(100, Math.round((m / goal) * 100)) : 0;
    el.innerHTML = (goal && m !== null ? '<div class="goal pxc"><div class="goal-head"><b>' + esc(t('goal_t')) + '</b><span>' + esc(t('goal_n').replace('%a', m).replace('%b', goal)) + '</span></div>' +
      '<div class="xpbar gold"><i style="width:' + pct + '%"></i><span>' + pct + '%</span></div></div>' : '') +
      '<div class="perks pxc"><div><b class="perks-t">' + esc(t('perks_t')) + '</b><ul>' + ['perk1', 'perk2', 'perk3'].map((k) => '<li>' + esc(t(k)) + '</li>').join('') + '</ul></div>' +
      (sup > 0 ? '<p class="sup-you">' + esc(t('sup_you')) + '</p>' : '<button class="btn btn-w" type="button" data-sponsor>' + esc(t('sup_be')) + '</button>') + '</div>';
  }
  /* отзывы как в Steam: «Рекомендую / Не рекомендую» и текст; один на проект, можно изменить */
  let rev = { pid: null, data: null, up: true };
  const revLabel = (up, down) => { const n = up + down; if (n < 5) return t('rev_few'); const r = up / n; return t(r >= 0.8 ? 'rev_vpos' : r >= 0.7 ? 'rev_pos' : r >= 0.4 ? 'rev_mix' : 'rev_neg'); };
  const THUMB = (dn) => '<svg viewBox="0 0 9 9" shape-rendering="crispEdges" aria-hidden="true"' + (dn ? ' style="transform:scaleY(-1)"' : '') + '><path d="M4 0h1v3h4v4H8v2H2V4h1V1h1zM0 4h1v5H0z"/></svg>';
  async function loadReviews(pid) {
    rev = { pid, data: null, up: true }; renderRev();
    try { const j = await api('reviews?pid=' + encodeURIComponent(pid)); if (rev.pid !== pid) return; rev.data = j.ok ? j : 'off'; if (j.mine) rev.up = j.mine.up; }
    catch (e) { if (rev.pid === pid) rev.data = 'off'; }
    renderRev();
  }
  function renderRev() {
    const box = $('#revbox'); if (!box) return;
    const d = rev.data;
    let h = '<h4>' + esc(t('rev_title')) + '</h4>';
    if (!d) { box.innerHTML = h + '<p class="rev-note">' + esc(t('rev_load')) + '</p>'; return; }
    if (d === 'off') { box.innerHTML = h + '<p class="rev-note">' + esc(t('rev_off')) + '</p>'; return; }
    const n = d.up + d.down;
    h += n ? '<div class="rev-sum"><b class="' + (n >= 5 && d.up / n < 0.4 ? 'neg' : 'pos') + '">' + esc(revLabel(d.up, d.down)) + '</b><span>' + THUMB() + d.up + '</span><span>' + THUMB(1) + d.down + '</span></div>' : '';
    const mine = d.mine;
    h += '<form class="rev-form" id="revform"><div class="rev-pick"><button type="button" class="' + (rev.up ? 'on' : '') + '" data-revup="1">' + THUMB() + esc(t('rev_up')) + '</button>' +
      '<button type="button" class="' + (!rev.up ? 'on dn' : '') + '" data-revup="0">' + THUMB(1) + esc(t('rev_down')) + '</button></div>' +
      '<textarea id="revtext" maxlength="800" rows="3" placeholder="' + esc(t('rev_ph')) + '">' + esc(mine ? mine.text : '') + '</textarea>' +
      '<div class="rev-go"><button class="btn btn-w" type="submit">' + esc(t('rev_send')) + '</button><span id="revmsg" role="status"></span></div></form>';
    h += d.list.length ? '<div class="rev-list">' + d.list.map((r) => '<article class="rev' + (r.me ? ' me' : '') + (r.eq && r.eq.bg ? ' bg-' + r.eq.bg : '') + '"><div class="rev-who">' + avatar(r.nick || r.seed, r.sup, r.eq) + petOf(r.eq) +
      '<span class="rev-nk"><b' + (nickCls(r.eq) ? ' class="' + nickCls(r.eq) + '" data-n="' + esc(r.nick || t('anon')) + '"' : '') + '>' + esc(r.nick || t('anon')) + (r.sup ? ' <i class="star">★</i>' : '') + '</b>' + titleOf(r.eq) + '</span><span class="rev-v ' + (r.up ? 'pos' : 'neg') + '">' + THUMB(!r.up) + esc(t(r.up ? 'rev_up' : 'rev_down')) + '</span>' +
      '<time>' + esc(fmtDate(new Date(r.ts).toISOString().slice(0, 10))) + '</time></div>' + (r.text ? '<p>' + esc(r.text) + '</p>' : '') + '</article>').join('') + '</div>'
      : '<p class="rev-note">' + esc(t('rev_none')) + '</p>';
    box.innerHTML = h;
    $('#revform').onsubmit = sendReview;
  }
  async function sendReview(e) {
    e.preventDefault();
    const pid = rev.pid, b = e.target.querySelector('[type=submit]'), msg = $('#revmsg'), text = $('#revtext').value;
    b.disabled = true; msg.textContent = '';
    try {
      await ensureAcct();
      const j = await api('reviews', 'POST', { pid, up: rev.up, text, lang });
      if (!j.ok) throw new Error('rev');
      rev.data = j; renderRev(); $('#revmsg').textContent = t('rev_ok');
      if (!me.f.critic) { me.f.critic = 1; gain(15); }
      loadScores();
    } catch (err) { b.disabled = false; msg.textContent = t('rev_err'); }
  }
  let scores = {};
  async function loadScores() {
    try { const j = await api('scores'); if (j.ok) { scores = j.scores || {}; paintScores(); } } catch (e) {}
  }
  function paintScores() {
    document.querySelectorAll('[data-sc]').forEach((el) => { const s = scores[el.dataset.sc]; if (!s || !(s.up + s.down)) { el.textContent = ''; return; }
      el.innerHTML = THUMB() + Math.round((s.up / (s.up + s.down)) * 100) + '% <small>(' + (s.up + s.down) + ')</small>'; el.title = revLabel(s.up, s.down); });
  }
  // после скачивания — раз за визит мягкая просьба поддержать (не спонсорам)
  let nudged = false;
  function nudge() {
    if (nudged || sup > 0) return; nudged = true;
    const el = document.createElement('div'); el.className = 'nudge pxc'; el.setAttribute('role', 'dialog');
    el.innerHTML = '<b>' + esc(t('thx_dl')) + '</b><p>' + esc(t('thx_dl_d')) + '</p><div><a class="btn btn-w" href="#support" data-nx>' + esc(t('nav_support')) + '</a><button class="btn btn-o" type="button" data-nx>' + esc(t('later')) + '</button></div>';
    document.body.appendChild(el);
    el.addEventListener('click', (e) => { if (e.target.closest('[data-nx]')) { if (e.target.closest('a')) closeSheet(); el.remove(); } });
    setTimeout(() => el.classList.add('on'), 30);
  }

  /* ---------- общее ---------- */
  function render() {
    applyUgc();
    document.documentElement.lang = lang;
    document.querySelectorAll('[data-t]').forEach((el) => { el.textContent = t(el.dataset.t); });
    $('#langs').innerHTML = '<button class="on" data-lt aria-haspopup="true" title="' + esc(L_NAME[lang]) + '">' + esc(L_SHORT[lang] || lang.toUpperCase()) + '</button>' +
      '<div class="langs-menu" hidden>' + LANGS.map((x) => x[0]).concat(Object.keys(L_NAME).filter((c) => !LANGS.some((x) => x[0] === c))).map((c, i) =>
        (i === LANGS.length ? '<hr>' : '') + '<button class="' + (c === lang ? 'on' : '') + '" data-l="' + c + '" lang="' + c + '">' + esc(L_NAME[c]) + '</button>').join('') + '</div>';
    $('#langs').hidden = false;
    if ($('#q')) $('#q').placeholder = t('search_ph');
    document.querySelectorAll('[data-tt]').forEach((el) => { el.title = t(el.dataset.tt); el.setAttribute('aria-label', t(el.dataset.tt)); });
    if ($('#q')) $('#q').setAttribute('aria-label', t('search_ph'));
    renderHero();
    renderEco();
    renderGrid();
    renderWs();
    renderNews();
    renderLib();
    passChip();
    renderSupX();
    paintScores();
    renderSupport();
    renderWall();
    renderPublish();
    observe();
    if (!$('#sheet').hidden) openSheet(location.hash.slice(1), false);
  }
  const tq = [];
  function note(msg) { tq.push(msg); if (tq.length === 1) setTimeout(nextNote, 0); }
  function nextNote() { if (!tq.length) return; toast(tq[0]); setTimeout(() => { tq.shift(); nextNote(); }, 2300); }
  function toast(msg) {
    const el = $('#toast');
    el.textContent = msg;
    el.classList.add('on');
    clearTimeout(toast.t);
    toast.t = setTimeout(() => el.classList.remove('on'), 1800);
  }

  document.addEventListener('click', (e) => {
    const g = (s) => e.target.closest(s);
    if (g('#passchip .wbal')) { e.preventDefault(); if (view !== 'library') { history.pushState(null, '', '#library'); setView('library'); } setTimeout(() => { const w = $('#wallet'); if (w) w.scrollIntoView({ behavior: REDUCED ? 'auto' : 'smooth', block: 'start' }); }, 60); return; }
    const va = g('a[href^="#"]');
    if (va && VIEWS.indexOf(va.getAttribute('href').slice(1)) >= 0 && !e.ctrlKey && !e.metaKey) {
      e.preventDefault(); const v = va.getAttribute('href').slice(1);
      if (v !== view || location.hash) history.pushState(null, '', v === 'projects' ? location.pathname + location.search : '#' + v);
      setView(v); return;
    }
    if (g('[data-lt]')) { const m = $('#langs .langs-menu'); if (m) m.hidden = !m.hidden; return; }
    if (!g('#langs') && $('#langs .langs-menu')) $('#langs .langs-menu').hidden = true;
    if (g('[data-l]')) {
      const c = g('[data-l]').dataset.l; try { localStorage.setItem('yg_lang', c); } catch (e) {}
      if (!loaded(c) || (qLang && qLang !== c)) { const u = new URL(location.href); u.searchParams.delete('lang'); location.href = u.href; return; }   // перевод ещё не скачан — перезагрузить с ним
      lang = c; render(); document.dispatchEvent(new CustomEvent('ylang', { detail: c })); return;
    }
    if (g('[data-slide]')) { const i = +g('[data-slide]').dataset.slide; if (i !== slide) go(i); return; }
    if (g('[data-submit]')) { const ws = view === 'workshop'; if (!$('#sheet').hidden) closeSheet(); history.pushState(null, '', '#publish'); setView('publish'); if (ws && !pb.edit) editGame(null, 'mods'); return; }
    if (pbClick(g)) return;
    if (g('[data-gbuy]')) { gpay(g('[data-gbuy]').dataset.gbuy, 'buy', 0, g('[data-gbuy]')); return; }
    if (g('[data-gtip]')) { gpay(location.hash.slice(1), 'tip', +g('[data-gtip]').dataset.gtip, g('[data-gtip]')); return; }
    if (g('[data-mlgo]')) { mailGo(g('[data-mlgo]').dataset.mlgo); return; }
    if (g('[data-mlstep]')) { const e = $('#mlemail'); if (e) ml.email = e.value.trim(); mailStep(g('[data-mlstep]').dataset.mlstep); return; }
    if (g('[data-mleye]')) { const p = $('#mlpass'); if (p) p.type = p.type === 'password' ? 'text' : 'password'; return; }
    if (g('[data-mailadd]')) { ml.step = 'reg'; openLogin(); return; }
    if (g('[data-greport]')) { const box = $('#grep'); if (box) { box.hidden = !box.hidden; box.innerHTML = '<p class="pass-hint">' + esc(t('g_rep_q')) + '</p><div class="g-reps">' + ['virus', 'adult', 'steal', 'broken', 'scam', 'other'].filter((k) => !(k === 'adult' && (P(location.hash.slice(1)) || {}).age18)).map((k) => '<button type="button" class="btn btn-o" data-grep="' + k + '">' + esc(t('g_rep_' + k)) + '</button>').join('') + '</div>'; } return; }
    if (g('[data-grep]')) { greport(location.hash.slice(1), g('[data-grep]').dataset.grep); return; }
    if (g('[data-wish]')) { toggleWish(g('[data-wish]').dataset.wish); return; }
    if (g('[data-sponsor]') || g('[data-topup]')) { becomeSponsor(); return; }
    if (g('[data-login]') || g('#loginchip')) { e.preventDefault(); openLogin(); return; }
    if (g('[data-lgok]')) { lgOk(g('[data-lgok]').dataset.lgok, g('[data-lgok]')); return; }
    if (g('[data-logout]')) { logout(g('[data-logout]')); return; }
    if (g('[data-myprof]')) { location.hash = '#social'; setTimeout(() => { if (window.YSocial && window.YSocial.openMe) window.YSocial.openMe(); }, 60); return; }
    if (g('[data-walref]')) { pulledAt = Date.now(); if (acct) pull(); else renderWallet(); return; }
    if (g('[data-buy]')) { buy(g('[data-buy]').dataset.buy, g('[data-buy]')); return; }
    if (g('[data-wear]')) { const b = g('[data-wear]'); wear(b.dataset.wear, b.dataset.item, b); return; }
    if (g('[data-revup]')) { rev.up = g('[data-revup]').dataset.revup === '1'; document.querySelectorAll('[data-revup]').forEach((b) => { const on = (b.dataset.revup === '1') === rev.up; b.classList.toggle('on', on); b.classList.toggle('dn', on && !rev.up); }); return; }
    if (g('[data-libtab]')) { libTab = g('[data-libtab]').dataset.libtab; renderLib(); return; }
    if (g('[data-alllangs]')) { allLangs = !allLangs; applyFilter(); renderWs(); return; }
    if (g('#rnd')) { const pool = PROJECTS.filter(shown).length ? PROJECTS.filter(shown) : PROJECTS.filter((x) => !x.preview); openSheet(pool[Math.floor(Math.random() * pool.length)].id); return; }
    if (g('a[data-own]')) own(g('a[data-own]').dataset.own);
    if (g('#chips [data-cat]') || g('[data-game]')) {
      if (g('[data-game]')) game = g('[data-game]').dataset.game; else { cat = g('[data-cat]').dataset.cat; game = 'all'; }
      applyFilter();
      return;
    }
    if (g('[data-close]')) { closeSheet(); return; }
    if (g('[data-shot]')) {
      const b = g('[data-shot]');
      $('#galmain').innerHTML = '<img src="' + b.dataset.shot + '" alt="">';
      fitGal();
      b.parentElement.querySelectorAll('button').forEach((x) => x.classList.toggle('on', x === b));
      return;
    }
    if (g('[data-nicksug]')) {   // взять предложенный свободный ник
      const v = nickSug; if (!v) return;
      setMyNick(v); const n = $('#nick'); if (n) n.value = v; const sn = $('#sxnick'); if (sn) sn.value = v;
      pushSoon(0); document.dispatchEvent(new CustomEvent('ynick')); return;
    }
    if (g('[data-gonick]')) {   // «сменить ник» из «Друзей» — поле одно, в пропуске
      e.preventDefault(); location.hash = '#library';
      setTimeout(() => { const n = $('#nick'); if (n) { n.scrollIntoView({ block: 'center' }); n.focus(); } }, 250); return;
    }
    if (g('[data-copynick]')) {
      const v = SUPPORT.discord;
      const ok = () => toast(t('copied_nick'));
      const fallback = () => { const ta = document.createElement('textarea'); ta.value = v; document.body.appendChild(ta); ta.select(); document.execCommand('copy'); ta.remove(); ok(); };
      if (navigator.clipboard) navigator.clipboard.writeText(v).then(ok, fallback); else fallback();
      return;
    }
    if (g('[data-copy]')) {
      const v = g('[data-copy]').dataset.copy;
      const fallback = () => { const ta = document.createElement('textarea'); ta.value = v; document.body.appendChild(ta); ta.select(); document.execCommand('copy'); ta.remove(); toast(t('copied')); };
      if (navigator.clipboard) navigator.clipboard.writeText(v).then(() => toast(t('copied')), fallback); else fallback();
      return;
    }
    if (g('.sx-news[data-open]')) { e.preventDefault(); openSheet(g('.sx-news[data-open]').dataset.open); return; }
    if (g('[data-open]') && !g('a')) openSheet(g('[data-open]').dataset.open);
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && !$('#sheet').hidden) closeSheet();
    if (e.key === 'Enter' && e.target.classList && e.target.classList.contains('tile')) openSheet(e.target.dataset.open);
  });
  let solid = false;
  addEventListener('scroll', () => { const v = scrollY > 40; if (v !== solid) { solid = v; $('#topbar').classList.toggle('solid', v); } }, { passive: true });
  /* 6 дек (владелец: «людям надоест листать вниз… рассортируй»): каждый раздел — своя страница, как вкладки в Steam.
     Адрес: #workshop, #news, #library, #support; магазин — без адреса или #projects. Кнопка «назад» в браузере работает. */
  const VIEWS = ['projects', 'workshop', 'news', 'library', 'support', 'publish', 'social', 'gabbo'];
  // 16 дек: мост для раздела «Друзья» (social.js) — аккаунт, запросы к серверу, аватар, переводы
  // 16 дек: «Друзья» показывают те же карточки игр и новости студии, что и магазин — одна система, а не отдельный сайт
  const yMini = (id) => { const p = typeof id === 'string' && id.indexOf('u-') !== 0 && P(id); return p && !p.preview ? mini(p) : ''; };
  function newsCard() {
    const n = NEWS_L[0]; if (!n) return '';
    const p = n.id && P(n.id);
    return '<a class="sx-news pxc" href="#news"' + (p ? ' data-open="' + p.id + '"' : '') + '><small>📰 ' + esc(t('sx_news')) + ' · ' + esc(fmtDate(n.d)) + '</small><b' + (p ? nl(p) : '') + '>' + esc(p ? T(p.name) : t('site_news')) + '</b><span>' + esc(T(n.t)) + '</span></a>';
  }
  window.YOMP = { api, ensureAcct, acct: () => acct, setAcct, avatar, esc, t, note, me, save, lang: () => lang, nickFrom, nickText, nickHtml, setMyNick, mini: yMini, newsCard };
  let view = 'projects';
  function setView(v, keepScroll) {
    if (VIEWS.indexOf(v) < 0) v = 'projects';
    const changed = v !== view; view = v;
    document.querySelectorAll('[data-view]').forEach((el) => { el.hidden = el.dataset.view !== v; });
    document.querySelectorAll('.nav a, #tabbar a').forEach((a) => a.classList.toggle('on', a.getAttribute('href') === '#' + v));
    document.body.dataset.page = v;
    if (v === 'publish' && (pb.list === null || changed)) loadMine();
    if (window.YSocial) window.YSocial.show(v === 'social');
    // 18 дек: Gabbo — отдельная страница. Ушли с неё — разговор и микрофон выключаются (секция скрыта, но остаётся в документе)
    if (window.YEcho) { if (v === 'gabbo') window.YEcho.mount($('#gabbobox')); else if (window.YEcho.active()) window.YEcho.leave(); }
    if (!keepScroll && (changed || v !== 'projects')) scrollTo({ top: 0, behavior: 'instant' });
    observe();
  }
  function route() {
    const h = location.hash.slice(1);
    if (P(h)) { openSheet(h, false); return; }
    if (!$('#sheet').hidden) { $('#sheet').hidden = true; document.body.classList.remove('lock'); }
    setView(h || 'projects');
  }
  addEventListener('hashchange', route);
  // иконки на первом экране слегка следуют за мышью
  addEventListener('mousemove', (e) => {
    const x = (e.clientX / innerWidth - 0.5) * 2, y = (e.clientY / innerHeight - 0.5) * 2;
    document.querySelectorAll('.icons svg').forEach((s, k) => { s.style.marginLeft = (x * (8 + k * 4)) + 'px'; s.style.marginTop = (y * (6 + k * 3)) + 'px'; });
  }, { passive: true });
  let rz = null;
  let lastW = innerWidth;
  addEventListener('resize', () => { if (innerWidth === lastW && innerHeight <= bg.H) return; lastW = innerWidth; clearTimeout(rz); rz = setTimeout(buildBg, 250); });

  $('#year').textContent = new Date().getFullYear();
  if ($('#dcnick')) $('#dcnick').textContent = SUPPORT.discord;
  render();   /* сначала текст и карточки, фон — следующим кадром (на слабом ПК страница видна раньше) */
  /* 16 дек: перевод мог догрузиться уже после первой отрисовки (медленная сеть) — тогда один раз пересобираем страницу на нужном языке */
  window.addEventListener('load', () => {
    let s2 = saved; try { s2 = localStorage.getItem('yg_lang') || saved; } catch (e) { /* без хранилища */ }
    const best = [qLang, s2].concat(navLangs, [regLang, 'en']).find((c) => c && L_NAME[c] && loaded(c)) || 'en';
    const eco = $('#eco'), et = UI.eco_t && UI.eco_t[best];
    if (best === lang && !(et && eco && eco.textContent.indexOf(et) < 0)) return;
    lang = best; render(); document.dispatchEvent(new CustomEvent('ylang', { detail: lang }));
  }, { once: true });
  requestAnimationFrame(() => setTimeout(() => { buildBg(); requestAnimationFrame(drawBg); }, 0));
  loader();
  loadSponsors();
  setTimeout(visit, REDUCED || !$('#loader') ? 300 : 2600);
  pull(); loadScores(); loadUgc(); loadPreview();
  checkMail();
  document.addEventListener('keydown', (e) => { if (e.key !== 'Enter' || !e.target.closest) return; if (e.target.closest('#mlemail, #mlpass')) { e.preventDefault(); mailGo(ml.step); } else if (e.target.closest('#mlcode')) { e.preventDefault(); mailGo('code'); } });
  document.addEventListener('input', (e) => { if (e.target.id === 'mlcode') { e.target.value = e.target.value.replace(/\D/g, '').slice(0, 6); if (e.target.value.length === 6) mailGo('code'); } });
  { const lt = new URLSearchParams(location.search).get('login'); if (/^[A-Za-z0-9_-]{22}$/.test(lt || '')) setTimeout(() => confirmLogin(lt), REDUCED || !$('#loader') ? 0 : 2400); }
  addEventListener('online', () => { if (cloud === 'off') pushSoon(0); });   // значки и опыт за визит — после заставки
  if ($('#q')) $('#q').addEventListener('input', (e) => { query = e.target.value.trim().toLowerCase(); applyFilter(); });
  setView(P(location.hash.slice(1)) ? 'projects' : location.hash.slice(1) || 'projects', true);
  if (P(location.hash.slice(1))) openSheet(location.hash.slice(1), false);
})();
