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
    if (!can()) { E.err = t('c_nobrowser'); return draw(); }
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

  // ---------- вид ----------
  const timeStr = () => { const s = Math.max(0, Math.round((Date.now() - E.t0) / 1000)); return String(Math.floor(s / 60)).padStart(2, '0') + ':' + String(s % 60).padStart(2, '0'); };
  function rulesView() {
    return '<div class="ye-card pxc"><h3>🎧 ' + esc(t('e_title')) + ' <small class="yc-test">' + esc(t('c_test')) + '</small></h3>' +
      '<p>' + esc(t('e_lead')) + '</p><ul class="ye-rules">' +
      ['e_r1', 'e_r2', 'e_r3', 'e_r4', 'e_r5', 'e_r6'].map((k) => '<li>' + esc(t(k)) + '</li>').join('') + '</ul>' +
      '<label class="ye-chk"><input type="checkbox" id="ye18"> ' + esc(t('e_18')) + '</label>' +
      '<label class="ye-chk"><input type="checkbox" id="yerules"> ' + esc(t('e_accept')) + '</label>' +
      (E.err ? '<p class="sx-err">' + esc(E.err) + '</p>' : '') +
      '<button class="btn btn-w" data-ye="ok">' + esc(t('e_go')) + '</button></div>';
  }
  function idleView() {
    const lang = E.lang || uiLang();
    return '<div class="ye-card pxc"><h3>🎧 ' + esc(t('e_title')) + ' <small class="yc-test">' + esc(t('c_test')) + '</small></h3><p>' + esc(t('e_lead')) + '</p>' +
      '<label class="sx-l">' + esc(t('e_lang')) + '<select id="yelang">' + LANGS.map((l) => '<option value="' + l + '"' + (l === lang ? ' selected' : '') + '>' + esc(l === 'any' ? t('e_any') : LNAME[l]) + '</option>').join('') + '</select></label>' +
      '<p class="sx-l">' + esc(t('e_topic')) + '</p><div class="chips ye-topics">' + TOPICS.map((k) => '<button class="' + (E.topic === k ? 'on' : '') + '" data-yt="' + k + '">' + esc(t('e_t_' + (k || 'any'))) + '</button>').join('') + '</div>' +
      (E.err ? '<p class="sx-err">' + esc(E.err) + '</p>' : E.note ? '<p class="sx-small">' + esc(E.note) + '</p>' : '') +
      '<button class="btn btn-w ye-big" data-ye="start">🎧 ' + esc(t('e_find')) + '</button>' +
      '<p class="sx-small">🔒 ' + esc(t('e_privacy')) + '</p>' +
      '<details class="sx-rest"><summary>' + esc(t('e_rules_t')) + '</summary><ul class="ye-rules">' + ['e_r1', 'e_r2', 'e_r3', 'e_r4', 'e_r5', 'e_r6'].map((k) => '<li>' + esc(t(k)) + '</li>').join('') + '</ul></details></div>';
  }
  function waitView() {
    return '<div class="ye-card pxc ye-wait"><div class="ye-pulse" aria-hidden="true"></div><h3>' + esc(t('e_searching')) + '</h3><p class="sx-small">' + esc(t('e_search_t')) + '</p>' +
      '<button class="btn btn-o" data-ye="stop">' + esc(t('e_stop')) + '</button></div>';
  }
  const REASONS = ['rude', 'sex', 'spam', 'minor', 'other'];
  function repBox() {
    return '<details class="ye-rep"><summary>🚩 ' + esc(t('e_report')) + '</summary><div class="sx-row sx-wrap">' + REASONS.map((r) => '<button class="btn btn-o" data-yr="' + r + '">' + esc(t('e_rr_' + r)) + '</button>').join('') + '</div></details>';
  }
  function talkView() {
    const fr = E.friend ? '<p class="ye-friend">🤝 ' + esc(t('e_now_friends')).replace('%n', esc(E.friend.nick || '')) + ' <button class="btn btn-o" data-ye="chat" data-id="' + esc(E.friend.id) + '">✉ ' + esc(t('e_write')) + '</button></p>' :
      E.iwant ? '<p class="sx-small">' + esc(t('e_fr_wait')) + '</p>' :
      '<button class="btn btn-o" data-ye="friend">➕ ' + esc(t('e_add')) + '</button>' + (E.fwant ? ' <span class="ye-fwant">' + esc(t('e_fwant')) + '</span>' : '');
    return '<div class="ye-card pxc ye-talk"><div class="ye-head"><b>🔊 ' + esc(t('e_stranger')) + '</b> <span class="yc-time" id="yetime">' + timeStr() + '</span>' +
      (E.topicNow ? ' <small>' + esc(t('e_t_' + E.topicNow)) + '</small>' : '') + ' <small class="yc-test">' + esc(t('c_test')) + '</small></div>' +
      '<p class="sx-small">🔒 ' + esc(t('e_live')) + '</p>' +
      '<div class="ye-btns"><button class="btn btn-w ye-big" data-ye="next">⏭ ' + esc(t('e_next')) + '</button>' +
      '<button class="btn btn-o" data-ye="mute">' + esc(E.muted ? t('c_unmute') : t('c_mute')) + '</button>' +
      '<button class="btn btn-o" data-ye="stop">' + esc(t('e_exit')) + '</button></div>' +
      '<div class="ye-frow">' + fr + '</div>' + repBox() +
      '<div class="ye-msgs" id="yemsgs">' + msgsHtml() + '</div><p class="ye-note" id="yenote">' + esc(E.note || '') + '</p>' +
      '<form class="sx-send" data-yf="1"><input id="yetxt" maxlength="300" autocomplete="off" placeholder="' + esc(t('e_txt_ph')) + '"><button class="btn btn-w">' + esc(t('m_send')) + '</button></form></div>';
  }
  function endedView() {
    const late = Date.now() - E.canRep > 110000;
    return '<div class="ye-card pxc"><h3>' + esc(E.note || t('e_gone')) + '</h3>' +
      (E.friend ? '<p class="ye-friend">🤝 ' + esc(t('e_now_friends')).replace('%n', esc(E.friend.nick || '')) + ' <button class="btn btn-o" data-ye="chat" data-id="' + esc(E.friend.id) + '">✉ ' + esc(t('e_write')) + '</button></p>' : '') +
      '<div class="ye-btns"><button class="btn btn-w ye-big" data-ye="again">⏭ ' + esc(t('e_next')) + '</button><button class="btn btn-o" data-ye="stop">' + esc(t('e_exit')) + '</button></div>' +
      (!E.rep && !late ? repBox() : '') + '</div>';
  }
  const msgsHtml = () => E.msgs.map((x) => '<p class="' + (x.me ? 'me' : '') + '">' + esc(x.s) + '</p>').join('');
  function drawMsgs() { const b = document.getElementById('yemsgs'); if (b) { b.innerHTML = msgsHtml(); b.scrollTop = b.scrollHeight; } }
  function drawNote() { const b = document.getElementById('yenote'); if (b) b.textContent = E.note || ''; }
  function draw() {
    if (!E.el || !E.el.isConnected) return;
    const ok = ls(OK_KEY) === '1';
    E.el.innerHTML = !ok ? rulesView() : E.st === 'wait' ? waitView() : E.st === 'talk' ? talkView() : E.st === 'ended' ? endedView() : idleView();
    clearInterval(E.timerT);
    if (E.st === 'talk') { E.timerT = setInterval(() => { const x = document.getElementById('yetime'); if (x) x.textContent = timeStr(); }, 1000); drawMsgs(); }
  }
  async function onClick(e) {
    const b = e.target.closest('[data-ye],[data-yt],[data-yr]'); if (!b || !E.el.contains(b)) return;
    if (b.dataset.yt !== undefined) { E.topic = b.dataset.yt; ls('yecho_topic', E.topic); return draw(); }
    if (b.dataset.yr) { send({ t: 'e_rep', why: b.dataset.yr }); return; }
    const a = b.dataset.ye;
    if (a === 'ok') {
      if (!document.getElementById('ye18').checked || !document.getElementById('yerules').checked) { E.err = t('e_need_ok'); return draw(); }
      ls(OK_KEY, '1'); E.err = ''; return draw();
    }
    if (a === 'start') { const s = document.getElementById('yelang'); if (s) { E.lang = s.value; ls('yecho_lang', E.lang); } b.disabled = true; return start(false); }
    if (a === 'next') { b.disabled = true; return start(true); }
    if (a === 'again') { b.disabled = true; return start(true); }
    if (a === 'stop') { leave(); return draw(); }
    if (a === 'mute') { E.muted = !E.muted; if (E.c && E.c.stream) E.c.stream.getAudioTracks().forEach((x) => { x.enabled = !E.muted; }); return draw(); }
    if (a === 'friend') { E.iwant = true; send({ t: 'e_friend' }); return draw(); }
    if (a === 'chat') { const id = b.dataset.id; leave(); if (window.YSocial && YSocial.openChatWith) YSocial.openChatWith(id); return; }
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
    if (TOPICS.indexOf(E.topic) < 0) E.topic = '';
    draw();
  }
  window.YEcho = { mount, active: () => E.st === 'wait' || E.st === 'talk', leave, _E: E };
})();
