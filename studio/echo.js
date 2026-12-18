/* 16 дек: «Эхо» — анонимный голосовой чат со случайным собеседником (тест). Вкладка в «Друзьях».
   - Только 18+: правила и галочка «мне есть 18» перед первым разговором.
   - Собеседник не знает ни ник, ни профиль, ни IP. Ключи шифрования — новые на каждый разговор (ECDH P-256 здесь, на устройстве),
     звук шифруется здесь и идёт через сервер YOMPIX, сервер его не слушает и не пишет.
   - Микрофон включается, только когда нашёлся собеседник, и выключается сразу после разговора.
   - Текст рядом: ссылки, номера, почта и @ники не отправляются (это проверяет сервер).
   - «Дальше» и «Жалоба» — одно нажатие. Ник открывается, только если оба нажали «Добавить в друзья». */
(function () {
  const Y = window.YOMP; if (!Y) return;
  const t = (k) => Y.t(k) || k, esc = Y.esc;
  const ENG = () => (window.YCall && YCall.engine) || null;
  const LANGS = ['ru', 'uk', 'en', 'es', 'pt', 'de', 'fr', 'pl', 'tr', 'it', 'any'];
  const LNAME = { ru: 'Русский', uk: 'Українська', en: 'English', es: 'Español', pt: 'Português', de: 'Deutsch', fr: 'Français', pl: 'Polski', tr: 'Türkçe', it: 'Italiano' };
  const TOPICS = ['', 'talk', 'games', 'music', 'study', 'night'];
  const OK_KEY = 'yecho_ok_v1';
  const E = { st: 'idle', lang: '', topic: '', pair: '', role: 0, kp: null, c: null, msgs: [], fwant: false, iwant: false, friend: null, note: '', err: '', t0: 0, muted: false, rep: false, el: null, timerT: 0, canRep: 0, hiddenSince: 0 };
  const ls = (k, v) => { try { if (v === undefined) return localStorage.getItem(k); localStorage.setItem(k, v); } catch (e) { return null; } };
  const b64 = (u8) => btoa(String.fromCharCode(...u8)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  const unb64 = (s) => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/') + '==='.slice((s.length + 3) % 4)), (c) => c.charCodeAt(0));
  const can = () => !!(window.YCall && YCall.can() && ENG());
  const uiLang = () => { const l = (Y.lang && Y.lang()) || document.documentElement.lang || 'en'; return LANGS.indexOf(l) >= 0 ? l : 'any'; };

  // ---------- ключи: новые на каждый разговор ----------
  async function newPair() {
    const kp = await crypto.subtle.generateKey({ name: 'ECDH', namedCurve: 'P-256' }, false, ['deriveBits']);
    const raw = new Uint8Array(await crypto.subtle.exportKey('raw', kp.publicKey));
    return { priv: kp.privateKey, pk: b64(raw) };
  }
  async function keyFor(kp, theirPk) {
    const theirs = await crypto.subtle.importKey('raw', unb64(theirPk), { name: 'ECDH', namedCurve: 'P-256' }, false, []);
    const bits = await crypto.subtle.deriveBits({ name: 'ECDH', public: theirs }, kp.priv, 256);
    const hk = await crypto.subtle.importKey('raw', bits, 'HKDF', false, ['deriveKey']);
    const salt = new TextEncoder().encode([kp.pk, theirPk].sort().join('.'));
    return crypto.subtle.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt, info: new TextEncoder().encode('yomp-echo-v1') }, hk, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  }

  // ---------- связь ----------
  let hooked = false;
  function hook() { if (hooked || !ENG()) return; hooked = true; ENG().on(onMsg); }
  const send = (o) => ENG() && ENG().send(o);
  async function ensureWs() { const g = ENG(); if (!g) return false; if (g.open()) return true; return g.connect(); }

  function stopMedia() { if (E.c) { try { ENG().stop(E.c); } catch (e) {} E.c = null; } clearInterval(E.timerT); }
  async function start(next) {
    E.err = ''; E.note = '';
    if (!can()) { E.err = t('g_nobr'); return draw(); }
    // 18 дек: экран Gabbo виден без входа; вход (Google + PIN) спрашиваем только сейчас. Сервер всё равно пускает только с аккаунтом.
    if (!window.YSocial || !YSocial.prep || !(await YSocial.prep())) { E.need = true; return draw(); }
    E.need = false;
    if (ENG().busy()) { E.err = t('c_f_busy_me'); return draw(); }
    if (!next) {   // разрешение на микрофон спрашиваем сразу, но сам микрофон тут же выключаем — включится в разговоре
      try { const s = await navigator.mediaDevices.getUserMedia({ audio: true }); s.getTracks().forEach((x) => x.stop()); } catch (e) { E.err = t('c_nomic'); return draw(); }
    }
    if (!(await ensureWs())) { E.err = t('e_net'); return draw(); }
    stopMedia();
    E.kp = await newPair(); E.pair = ''; E.msgs = []; E.fwant = false; E.iwant = false; E.friend = null; E.rep = false; E.muted = false;
    E.st = 'wait'; draw();
    if (next) send({ t: 'e_next', pk: E.kp.pk });
    else send({ t: 'e_join', adult: true, lang: E.lang || uiLang(), topic: E.topic, pk: E.kp.pk });
  }
  function leave() {
    if (E.st === 'wait' || E.st === 'talk') send({ t: 'e_leave' });
    stopMedia(); E.st = 'idle'; E.pair = ''; E.kp = null;
  }
  async function onMsg(m) {
    if (m.t === 'e_lost') { if (E.st === 'wait' || E.st === 'talk') { stopMedia(); E.st = 'ended'; E.note = t('c_e_lost'); draw(); } return; }
    if (m.t === 'e_wait') { if (E.st === 'wait') draw(); return; }
    if (m.t === 'e_none') { if (E.st === 'wait') { E.st = 'idle'; E.note = t('e_none'); draw(); } return; }
    if (m.t === 'e_fail') {
      if (m.why === 'fast') { if (E.st === 'wait') setTimeout(() => { if (E.st === 'wait') send({ t: 'e_join', adult: true, lang: E.lang || uiLang(), topic: E.topic, pk: E.kp.pk }); }, 1600); return; }
      E.st = 'idle'; stopMedia(); E.err = t('e_f_' + m.why) || t('e_net'); return draw();
    }
    if (m.t === 'e_match') {
      if (E.st !== 'wait' || !E.kp) return;
      E.pair = m.id; E.role = m.role; E.t0 = Date.now(); E.topicNow = m.topic || ''; E.langNow = m.lang || '';
      const c = { role: m.role, muted: false };
      try {
        c.key = await keyFor(E.kp, m.pk);
        if (!(await ENG().mic(c))) { send({ t: 'e_leave' }); E.st = 'idle'; return draw(); }
        if (E.pair !== m.id) { ENG().stop(c); return; }
        E.c = c; await ENG().audio(c);
      } catch (e) { stopMedia(); send({ t: 'e_leave' }); E.st = 'idle'; E.err = t('c_nobrowser'); return draw(); }
      E.st = 'talk'; draw(); try { if (navigator.vibrate) navigator.vibrate(80); } catch (e) {}
      return;
    }
    if (m.id && m.id !== E.pair && m.t !== 'e_end') return;
    if (m.t === 'e_end') {
      if (m.why === 'elsewhere') { stopMedia(); E.st = 'idle'; E.note = t('e_elsewhere'); return draw(); }
      if (E.st !== 'talk' || (m.id && m.id !== E.pair)) return;
      stopMedia(); E.st = 'ended'; E.canRep = Date.now(); E.note = m.why === 'limit' ? t('e_limit') : m.why === 'lost' ? t('c_e_lost') : t('e_gone');
      return draw();
    }
    if (m.t === 'e_txt' || m.t === 'e_txtok') { E.msgs.push({ me: m.t === 'e_txtok', s: m.s }); if (E.msgs.length > 60) E.msgs.shift(); return drawMsgs(); }
    if (m.t === 'e_txtno') { E.note = t('e_no_' + m.why) || t('e_no_bad'); return drawNote(); }
    if (m.t === 'e_fwant') { E.fwant = true; return draw(); }
    if (m.t === 'e_friends') { E.friend = m.user || null; return draw(); }
    if (m.t === 'e_repd') { E.rep = true; E.note = m.err === 'none' ? t('e_rep_late') : t('e_rep_ok'); if (E.st === 'talk') { stopMedia(); E.st = 'ended'; } return draw(); }
  }

  // ---------- вид (17 дек: новый вид Gabbo — плитки языков, значки, круглые кнопки) ----------
  const IC = {
    mic: '<path d="M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3"/>',
    micoff: '<path d="M9 9v3a3 3 0 0 0 5.1 2.1M15 9.3V6a3 3 0 0 0-5.7-1.3"/><path d="M5 11a7 7 0 0 0 11.3 5.5M19 11a7 7 0 0 1-.6 2.8M12 18v3M3 3l18 18"/>',
    globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c2.6 2.6 3.8 5.6 3.8 9s-1.2 6.4-3.8 9c-2.6-2.6-3.8-5.6-3.8-9S9.4 5.6 12 3z"/>',
    lock: '<rect x="5" y="11" width="14" height="10" rx="1"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>',
    mask: '<path d="M3 8c3-2 15-2 18 0 0 5-2 9-5 9-2 0-2.5-2-4-2s-2 2-4 2c-3 0-5-4-5-9z"/><path d="M8 11h2M14 11h2"/>',
    next: '<path d="M5 5l9 7-9 7zM18 5v14"/>',
    exit: '<path d="M4 15c4.5-4 11.5-4 16 0l-2.5 2.5-3-1.5v-2.2a9 9 0 0 0-5 0V16l-3 1.5z"/>',
    flag: '<path d="M5 21V4M5 4h11l-2 4 2 4H5"/>',
    plus: '<circle cx="9" cy="8" r="4"/><path d="M2 21c0-4 3-6 7-6s7 2 7 6M19 8v6M16 11h6"/>',
    chat: '<path d="M4 5h16v11H9l-5 4z"/>',
    shield: '<path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"/><path d="M9 12l2 2 4-4"/>',
  };
  const ic = (n) => '<svg class="gb-i" viewBox="0 0 24 24" aria-hidden="true">' + IC[n] + '</svg>';
  const wave = (n) => '<span class="gb-wave" aria-hidden="true">' + Array.from({ length: n }, (_, i) => '<i style="--d:' + ((i * 137) % 9) / 10 + 's"></i>').join('') + '</span>';
  const okLang = (l) => LANGS.indexOf(l) >= 0;
  const langLabel = (l) => (l === 'any' ? t('e_any_l') : LNAME[l] || l);
  const timeStr = () => { const s = Math.max(0, Math.round((Date.now() - E.t0) / 1000)); return String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0'); };
  const RULES = ['e_r1', 'e_r2', 'e_r3', 'e_r4', 'e_r5', 'e_r6'];
  const RIC = ['shield', 'mask', 'lock', 'chat', 'flag', 'shield'];
  function hero() {
    return '<header class="gb-hero pxc"><div class="gb-logo" aria-hidden="true">' + wave(5) + '</div><div class="gb-hero-t">' +
      '<h3>Gabbo <small class="yc-test">' + esc(t('c_test')) + '</small></h3><p>' + esc(t('e_lead')) + '</p>' +
      '<ul class="gb-pills"><li>' + ic('mask') + esc(t('e_p_anon')) + '</li><li>' + ic('lock') + esc(t('e_p_enc')) + '</li><li><b>18+</b></li></ul></div></header>';
  }
  const rulesList = () => '<ul class="gb-rules">' + RULES.map((k, i) => '<li>' + ic(RIC[i]) + '<span>' + esc(t(k)) + '</span></li>').join('') + '</ul>';
  const noBr = () => (can() ? '' : '<p class="gb-nobr pxc">' + esc(t('g_nobr')) + '</p>');
  const needBox = () => (E.need ? '<div class="gb-need"><p>' + esc(t('g_need')).replace('%s', esc(t('nav_social'))) + '</p><button type="button" class="btn btn-w" data-ye="login">' + esc(t('g_need_go')) + '</button></div>' : '');
  const msgLine = () => (E.err ? '<p class="sx-err gb-msg">' + esc(E.err) + '</p>' : E.note ? '<p class="gb-msg">' + esc(E.note) + '</p>' : '');
  function rulesView() {
    return '<div class="gb">' + hero() + noBr() + '<section class="gb-card pxc">' + rulesList() +
      '<label class="gb-chk"><input type="checkbox" id="ye18"><span>' + esc(t('e_18')) + '</span></label>' +
      '<label class="gb-chk"><input type="checkbox" id="yerules"><span>' + esc(t('e_accept')) + '</span></label>' +
      msgLine() + '<button class="gb-go" data-ye="ok">' + esc(t('e_go')) + '</button></section></div>';
  }
  function langTiles(cur) {
    const mine = uiLang();
    const order = [mine].concat(['any'], LANGS.filter((l) => l !== mine && l !== 'any')).filter((l, i, a) => a.indexOf(l) === i);
    return '<div class="gb-langs" role="group" aria-label="' + esc(t('e_lang')) + '">' + order.map((l) =>
      '<button type="button" class="gb-lang' + (l === 'any' ? ' gb-any' : '') + '" data-yl="' + l + '" aria-pressed="' + (l === cur) + '">' +
      (l === 'any' ? '<span class="gb-code">' + ic('globe') + '</span><span class="gb-ln"><b>' + esc(t('e_any_l')) + '</b><small>' + esc(t('e_any_d')) + '</small></span>'
        : '<span class="gb-code">' + l.toUpperCase() + '</span><span class="gb-ln"><b>' + esc(LNAME[l]) + '</b></span>') + '</button>').join('') + '</div>';
  }
  function idleView() {
    const cur = okLang(E.lang) ? E.lang : uiLang();
    return '<div class="gb">' + hero() + noBr() +
      '<section class="gb-card pxc"><h4 class="gb-h">' + esc(t('e_lang')) + '</h4>' + langTiles(cur) +
      '<h4 class="gb-h">' + esc(t('e_topic')) + '</h4><div class="gb-topics">' + TOPICS.map((k) => '<button type="button" aria-pressed="' + (E.topic === k) + '" data-yt="' + k + '">' + esc(t('e_t_' + (k || 'any'))) + '</button>').join('') + '</div>' +
      msgLine() + needBox() +
      '<button class="gb-go" data-ye="start">' + ic('mic') + '<span>' + esc(t('e_find')) + '</span></button>' +
      '<p class="gb-priv">' + ic('lock') + '<span>' + esc(t('e_privacy')) + '</span></p></section>' +
      '<details class="gb-more pxc"><summary>' + esc(t('e_rules_t')) + '</summary>' + rulesList() + '</details></div>';
  }
  const tags = (l, tp) => '<div class="gb-tags">' + (l ? '<span>' + (l === 'any' ? ic('globe') : '<b>' + esc(l.toUpperCase()) + '</b>') + esc(langLabel(l)) + '</span>' : '') +
    (tp ? '<span>' + esc(t('e_t_' + tp)) + '</span>' : '') + '</div>';
  function waitView() {
    return '<div class="gb"><section class="gb-card pxc gb-wait"><div class="gb-radar" aria-hidden="true"><i></i><i></i><i></i><span>' + ic('mic') + '</span></div>' +
      '<h3>' + esc(t('e_searching')) + '</h3><p class="gb-sub">' + esc(t('e_search_t')) + '</p>' + tags(okLang(E.lang) ? E.lang : uiLang(), E.topic) +
      '<span class="gb-time" id="yetime">' + timeStr() + '</span>' +
      '<button class="btn btn-o" data-ye="stop">' + esc(t('e_stop')) + '</button></section></div>';
  }
  const REASONS = ['rude', 'sex', 'spam', 'minor', 'other'];
  function repBox() {
    return '<details class="gb-rep"><summary>' + ic('flag') + esc(t('e_report')) + '</summary><div class="gb-reasons">' + REASONS.map((r) => '<button type="button" data-yr="' + r + '">' + esc(t('e_rr_' + r)) + '</button>').join('') + '</div></details>';
  }
  const friendLine = () => '<p class="gb-friend">' + ic('plus') + '<span>' + esc(t('e_now_friends')).replace('%n', esc(E.friend.nick || '')) + '</span> <button class="btn btn-w" data-ye="chat" data-id="' + esc(E.friend.id) + '">' + esc(t('e_write')) + '</button></p>';
  function talkView() {
    const fr = E.friend ? friendLine() :
      E.iwant ? '<p class="gb-sub">' + esc(t('e_fr_wait')) + '</p>' :
      '<button type="button" class="gb-soft" data-ye="friend">' + ic('plus') + esc(t('e_add')) + '</button>' + (E.fwant ? ' <span class="gb-fwant">' + esc(t('e_fwant')) + '</span>' : '');
    return '<div class="gb"><section class="gb-card pxc gb-talk">' +
      '<div class="gb-peer"><div class="gb-ava' + (E.muted ? ' muted' : '') + '" aria-hidden="true">' + ic('mask') + '</div>' +
      '<b>' + esc(t('e_stranger')) + '</b><span class="gb-time" id="yetime">' + timeStr() + '</span>' + wave(14) + tags(E.langNow, E.topicNow) + '</div>' +
      '<p class="gb-priv">' + ic('lock') + '<span>' + esc(t('e_live')) + '</span></p>' +
      '<div class="gb-ctl">' +
      '<button type="button" class="gb-rb' + (E.muted ? ' on' : '') + '" data-ye="mute" aria-pressed="' + E.muted + '">' + ic(E.muted ? 'micoff' : 'mic') + '<small>' + esc(E.muted ? t('c_unmute') : t('c_mute')) + '</small></button>' +
      '<button type="button" class="gb-rb gb-main" data-ye="next">' + ic('next') + '<small>' + esc(t('e_next')) + '</small></button>' +
      '<button type="button" class="gb-rb gb-end" data-ye="stop">' + ic('exit') + '<small>' + esc(t('e_exit')) + '</small></button></div>' +
      '<div class="gb-row">' + fr + repBox() + '</div>' +
      '<div class="ye-msgs gb-msgs" id="yemsgs">' + msgsHtml() + '</div><p class="ye-note" id="yenote">' + esc(E.note || '') + '</p>' +
      '<form class="sx-send gb-send" data-yf="1"><input id="yetxt" maxlength="300" autocomplete="off" placeholder="' + esc(t('e_txt_ph')) + '"><button class="btn btn-w">' + esc(t('m_send')) + '</button></form></section></div>';
  }
  function endedView() {
    const late = Date.now() - E.canRep > 110000;
    return '<div class="gb"><section class="gb-card pxc gb-ended"><div class="gb-ava off" aria-hidden="true">' + ic('mask') + '</div><h3>' + esc(E.note || t('e_gone')) + '</h3>' +
      (E.friend ? friendLine() : '') +
      '<div class="gb-ctl"><button type="button" class="gb-rb gb-main" data-ye="again">' + ic('next') + '<small>' + esc(t('e_next')) + '</small></button>' +
      '<button type="button" class="gb-rb gb-end" data-ye="stop">' + ic('exit') + '<small>' + esc(t('e_exit')) + '</small></button></div>' +
      (!E.rep && !late ? repBox() : '') + '</section></div>';
  }
  const msgsHtml = () => E.msgs.map((x) => '<p class="' + (x.me ? 'me' : '') + '">' + esc(x.s) + '</p>').join('');
  function drawMsgs() { const b = document.getElementById('yemsgs'); if (b) { b.innerHTML = msgsHtml(); b.scrollTop = b.scrollHeight; } }
  function drawNote() { const b = document.getElementById('yenote'); if (b) b.textContent = E.note || ''; }
  function draw() {
    if (!E.el || !E.el.isConnected) return;
    const ok = ls(OK_KEY) === '1';
    E.el.innerHTML = !ok ? rulesView() : E.st === 'wait' ? waitView() : E.st === 'talk' ? talkView() : E.st === 'ended' ? endedView() : idleView();
    clearInterval(E.timerT);
    if (E.st === 'wait') E.tw = E.tw || Date.now(); else E.tw = 0;
    if (E.st === 'talk' || E.st === 'wait') E.timerT = setInterval(() => { const x = document.getElementById('yetime'); if (x) x.textContent = E.st === 'wait' ? waitStr() : timeStr(); }, 1000);
    if (E.st === 'wait') { const x = document.getElementById('yetime'); if (x) x.textContent = waitStr(); }
    if (E.st === 'talk') drawMsgs();
  }
  const waitStr = () => { const s = Math.max(0, Math.round((Date.now() - (E.tw || Date.now())) / 1000)); return String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0'); };
  async function onClick(e) {
    const b = e.target.closest('[data-ye],[data-yt],[data-yr],[data-yl]'); if (!b || !E.el.contains(b)) return;
    if (b.dataset.yl !== undefined) {   // язык: только из списка, сразу запоминаем
      if (!okLang(b.dataset.yl)) return; E.lang = b.dataset.yl; ls('yecho_lang', E.lang);
      E.el.querySelectorAll('[data-yl]').forEach((x) => x.setAttribute('aria-pressed', String(x === b))); return;
    }
    if (b.dataset.yt !== undefined) { if (TOPICS.indexOf(b.dataset.yt) < 0) return; E.topic = b.dataset.yt; ls('yecho_topic', E.topic);
      E.el.querySelectorAll('[data-yt]').forEach((x) => x.setAttribute('aria-pressed', String(x === b))); return; }
    if (b.dataset.yr) { send({ t: 'e_rep', why: b.dataset.yr }); return; }
    const a = b.dataset.ye;
    if (a === 'ok') {
      if (!document.getElementById('ye18').checked || !document.getElementById('yerules').checked) { E.err = t('e_need_ok'); return draw(); }
      ls(OK_KEY, '1'); E.err = ''; return draw();
    }
    if (a === 'start') { if (!okLang(E.lang)) E.lang = uiLang(); ls('yecho_lang', E.lang); b.disabled = true; return start(false); }
    if (a === 'next') { b.disabled = true; return start(true); }
    if (a === 'again') { b.disabled = true; return start(true); }
    if (a === 'stop') { leave(); return draw(); }
    if (a === 'mute') { E.muted = !E.muted; if (E.c && E.c.stream) E.c.stream.getAudioTracks().forEach((x) => { x.enabled = !E.muted; }); return draw(); }
    if (a === 'friend') { E.iwant = true; send({ t: 'e_friend' }); return draw(); }
    if (a === 'chat') { const id = b.dataset.id; leave(); if (window.YSocial && YSocial.openChatWith) { YSocial.openChatWith(id); if (location.hash !== '#social') location.hash = '#social'; } return; }
    if (a === 'login') { try { sessionStorage.setItem('yg_after', String(Date.now())); } catch (e) {} E.need = false; location.hash = '#social'; return; }
  }
  function onSubmit(e) {
    if (!e.target.closest('[data-yf]')) return;
    e.preventDefault();
    const i = document.getElementById('yetxt'); const s = (i.value || '').trim(); if (!s || E.st !== 'talk') return;
    send({ t: 'e_txt', s }); i.value = '';
  }
  // вкладку закрыли или ушли со страницы — разговор и микрофон выключаются
  setInterval(() => { if ((E.st === 'wait' || E.st === 'talk') && (!E.el || !E.el.isConnected)) leave(); }, 1000);
  addEventListener('pagehide', () => { if (E.st === 'wait' || E.st === 'talk') send({ t: 'e_leave' }); });

  function mount(el) {
    hook();
    if (E.el !== el) { E.el = el; el.addEventListener('click', onClick); el.addEventListener('submit', onSubmit); }
    if (!E.lang) E.lang = ls('yecho_lang') || ''; if (!E.topic) E.topic = ls('yecho_topic') || '';
    if (!okLang(E.lang)) E.lang = '';
    if (TOPICS.indexOf(E.topic) < 0) E.topic = '';
    draw();
  }
  window.YEcho = { mount, active: () => E.st === 'wait' || E.st === 'talk', leave, _E: E };
  // открыли сразу /studio/#gabbo — app.js показал страницу раньше, чем загрузился этот файл
  if (location.hash === '#gabbo') { const el = document.getElementById('gabbobox'); if (el) mount(el); }
})();
