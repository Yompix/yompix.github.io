/* 16 дек: раздел «Друзья» (#social) — анонимная сеть YOMP (владелец: «как у Facebook и Steam в одной моей сети»,
   «реально анонимно, а не как ТГ»). Сервер — /api/site/s/ (office-dreams/server/social.js на Railway).
   - Вход: ник + ключ шифрования на этом устройстве (social-crypto.js). Telegram, почта, телефон не нужны.
   - Личные сообщения шифруются здесь же; сервер видит только шифр. Код восстановления — единственная копия ключа.
   - Опрос сервера раз в 4 с, когда открыт чат, и раз в 20 с в остальном разделе; вне раздела — не опрашиваем.
   - Защита (16 дек, владелец: «обезопасить пользователей от любых плохих сценариев»): код безопасности пары и предупреждение,
     если у собеседника сменился ключ (сервер не может тихо подменить ключ); PIN на устройстве + автоблок; исчезающие сообщения;
     метка #id рядом с ником.
   Работает через мост window.YOMP из app.js (api, аккаунт, аватар, переводы). */
(function () {
  'use strict';
  const Y = window.YOMP, C = window.YCrypt;
  const root = document.getElementById('socialbox');
  if (!Y || !C || !root || !window.crypto || !crypto.subtle) { if (root) root.textContent = 'Нужен современный браузер (HTTPS).'; return; }
  const t = Y.t, esc = Y.esc, $ = (s) => root.querySelector(s);
  const KEY = 'yg_ekey';
  let ek = null;   // { acc, jwk, pk, old: [{ jwk, pk }], lock?, auto? } — с PIN секрет (jwk, old) лежит только зашифрованным в lock
  let pinK = null;   // ключ из PIN — в памяти, пока открыто (чтобы пересохранять без PIN)
  try { ek = JSON.parse(localStorage.getItem(KEY) || 'null'); } catch (e) {}
  const locked = () => !!(ek && ek.lock && !ek.jwk);
  async function saveEk() {
    try {
      if (ek && ek.lock && ek.jwk && pinK) ek.lock = await C.pinReseal(pinK, ek.lock, { jwk: ek.jwk, old: ek.old || [] });
      localStorage.setItem(KEY, JSON.stringify(ek && ek.lock ? { acc: ek.acc, pk: ek.pk, lock: ek.lock, auto: ek.auto || 15 } : ek));
    } catch (e) {}
  }
  // ключи собеседников, которые этот браузер уже видел (16 дек): если сервер подсунет другой ключ — предупредим
  const PINS = 'yg_pins';
  let pins = {}; try { pins = JSON.parse(localStorage.getItem(PINS) || '{}') || {}; } catch (e) {}
  const myPins = () => { const a = ek && ek.acc; if (!a) return {}; return pins[a] || (pins[a] = {}); };
  const savePins = () => { try { localStorage.setItem(PINS, JSON.stringify(pins)); } catch (e) {} };
  function keyState(u, seed) {   // first — первый раз, same — тот же, verified — тот же и сверен, changed — ключ сменился
    if (!u || !u.pk) return '';
    const P = myPins(), p = P[u.id];
    if (!p) { P[u.id] = { pk: u.pk, keys: [...new Set([u.pk].concat(seed || []))].slice(-10), ok: false }; savePins(); return 'first'; }
    return p.pk === u.pk ? (p.ok ? 'verified' : 'same') : 'changed';
  }
  function acceptKey(u) { const P = myPins(), p = P[u.id] || { keys: [] }; P[u.id] = { pk: u.pk, keys: [...new Set((p.keys || []).concat(u.pk))].slice(-10), ok: false, was: !!p.ok }; savePins(); }
  const knownKey = (id, pk) => { const p = myPins()[id]; return !p || (p.keys || []).includes(pk); };
  const S = { ttl: 0, ttlBy: '', keySt: '', safe: '', on: false, tab: 'feed', ftab: 'all', me: null, chats: [], chat: null, msgs: [], last: 0, user: null, posts: [], more: false, found: [], q: '', unread: 0, reqs: 0, busy: false, shop: null, err: '' };
  let pollT = 0;

  const api = async (path, method, body) => { try { return await Y.api('s/' + path, method, body); } catch (e) { return { ok: false, err: 'net', _st: 0 }; } };
  const errText = (j) => (j && j.err === 'words' ? t('e_words') + (j.why || []).join(', ') : t('e_' + ((j && j.err) || 'net')) || t('e_net'));
  const ago = (ts) => {
    const s = Math.max(0, (Date.now() - ts) / 1000);
    if (s < 60) return t('ago_now');
    const L = Y.lang(), f = (n, u) => { try { return new Intl.RelativeTimeFormat(L, { numeric: 'auto' }).format(-n, u); } catch (e) { return n + ' ' + u; } };
    if (s < 3600) return f(Math.floor(s / 60), 'minute');
    if (s < 86400) return f(Math.floor(s / 3600), 'hour');
    return new Date(ts).toLocaleDateString(L);
  };
  const ava = (u) => Y.avatar(u.seed || u.id, u.sup, u.eq);
  const nick = (u) => esc((u && u.nick) || '—') + (u && u.admin ? ' <span class="sx-adm" title="' + esc(t('adm_tip')) + '">★ ' + esc(t('adm_badge')) + '</span>' : '');   // значок ставит сервер, ником не подделать
  const isAdm = () => !!(S.me && S.me.admin);
  const ready = () => { const a = Y.acct(); return !!(a && ek && ek.acc === a.id && !locked() && S.me && S.me.pk === ek.pk && S.me.me && S.me.me.nick); };
  const tag = (u) => ' <small class="sx-tag" title="' + esc(t('k_tag')) + '">#' + esc(u.seed || String(u.id).slice(0, 6)) + '</small>';   // у двух «Lite» разные метки — так не перепутать

  // ---------- PIN и автоблок ----------
  let lastAct = Date.now();
  const touch = () => { lastAct = Date.now(); };
  const failOf = () => { try { return JSON.parse(localStorage.getItem('yg_pinfail') || 'null') || { n: 0, until: 0 }; } catch (e) { return { n: 0, until: 0 }; } };
  const setFail = (f) => { try { localStorage.setItem('yg_pinfail', JSON.stringify(f)); } catch (e) {} };
  async function unlock(pin) {
    const f = failOf();
    if (Date.now() < f.until) { S.err = t('pin_wait').replace('%s', Math.ceil((f.until - Date.now()) / 1000)); return draw(); }
    const box = root.querySelector('.sx-join'); if (box) box.innerHTML = '<p class="sx-prog">' + esc(t('pin_opening')) + '</p>';
    const r = await C.pinOpen(String(pin || ''), ek.lock);
    if (!r) { f.n = (f.n || 0) + 1; if (f.n >= 5) f.until = Date.now() + Math.min(900e3, 30e3 * Math.pow(2, f.n - 5)); setFail(f); S.err = t('pin_bad'); return draw(); }
    setFail({ n: 0, until: 0 }); ek.jwk = r.obj.jwk; ek.old = r.obj.old || []; pinK = r.key; S.err = ''; touch();
    await loadMe(); if (ready() && !S.posts.length && S.tab === 'feed') await loadFeed();
    draw(); poll();
  }
  function lockNow() {
    if (!ek || !ek.lock || !ek.jwk) return;
    ek.jwk = null; ek.old = []; pinK = null; plain.clear(); C.forget();
    S.chat = null; S.msgs = []; S.user = null; S.showCode = false; S.safe = ''; clearTimeout(pollT); draw();
  }
  setInterval(() => { if (ek && ek.lock && ek.jwk && Date.now() - lastAct > (ek.auto || 15) * 60e3) lockNow(); }, 15000);
  ['pointerdown', 'keydown'].forEach((ev) => root.addEventListener(ev, touch, true));
  async function setPin(p1, p2) {
    p1 = String(p1 || ''); if (p1.length < 4) return Y.note(t('pin_short'));
    if (p1 !== String(p2 || '')) return Y.note(t('pin_diff'));
    const r = await C.pinLock(p1, { jwk: ek.jwk, old: ek.old || [] });
    ek.lock = r.lock; ek.auto = ek.auto || 15; pinK = r.key; await saveEk(); Y.note(t('pin_set')); draw();
  }

  // ---------- вход ----------
  async function join(nickIn) {
    const n = String(nickIn || '').trim().slice(0, 20);
    if (n.replace(/\s/g, '').length < 2) { S.err = t('sx_nick_need'); return draw(); }
    S.busy = true; S.err = ''; draw();
    try {
      const a = await Y.ensureAcct();
      if (Y.me.nick !== n || !(S.me && S.me.me && S.me.me.nick)) { Y.me.nick = n; Y.save(); const r = await Y.api('me', 'PUT', { data: Y.me }); if (Y.nickFrom) Y.nickFrom(r); if (r && r.nickErr) { S.busy = false; S.err = Y.nickText ? Y.nickText() : t('e_nick_bad'); return draw(); } }
      if (!ek || ek.acc !== a.id) { const k = await C.newKey(); ek = { acc: a.id, jwk: k.jwk, pk: k.pk, old: [] }; saveEk(); }
      await sendKey(true);
    } catch (e) { S.err = t('e_net'); }
    S.busy = false; await loadMe();
    if (!S.err && S.me && S.me.me && !S.me.me.nick) S.err = (Y.nickText && Y.nickText()) || t('e_nick_bad');   // сервер не принял ник — объясняем почему
    draw();
  }
  async function sendKey(fresh) {
    const a = Y.acct();
    const bits = (S.me && S.me.powBits) || 18;
    const pow = await C.pow(a.id, ek.pk, bits, () => { const p = $('.sx-prog'); if (p) p.textContent += '.'; });
    const j = await api('key', 'POST', { pk: ek.pk, pow });
    if (!j.ok) throw new Error(j.err || 'key');
    if (fresh) S.showCode = true;
  }
  async function restore(code) {
    const r = C.restore(code);
    if (!r) { S.err = t('sx_code_bad'); return draw(); }
    try { const pk = await C.pkOf(r.jwk); ek = { acc: r.id, jwk: r.jwk, pk, old: [] }; } catch (e) { S.err = t('sx_code_bad'); return draw(); }
    const j = await Y.api('me', 'GET', null, { id: r.id, key: r.key }).catch(() => ({}));
    if (!j || !j.ok) { S.err = t('sx_code_bad'); return draw(); }
    if (j.data && typeof j.data === 'object') { Object.keys(j.data).forEach((k) => { Y.me[k] = j.data[k]; }); Y.save(); }   // профиль с сервера, чтобы новое устройство не затёрло его пустым
    await saveEk(); try { localStorage.removeItem('yg_pinfail'); } catch (e) {} Y.setAcct({ id: r.id, key: r.key }); location.reload();
  }
  async function loadMe() {
    if (!Y.acct()) { S.me = null; return; }
    const j = await api('me');
    if (j.ok) {
      S.me = j;
      // ключ на сервере другой (вход с другого устройства) — этот ключ становится основным, старый остаётся для старых сообщений
      if (ek && ek.acc === Y.acct().id && j.pk !== ek.pk && j.me.nick) { try { await sendKey(false); const k = await api('me'); if (k.ok) S.me = k; } catch (e) {} }
    } else if (j._st === 401) S.me = null;
  }

  // ---------- шифр ----------
  function keyFor(box) {   // мой ключ, которым зашифровано это сообщение (текущий или старый)
    const all = [{ jwk: ek.jwk, pk: ek.pk }].concat(ek.old || []);
    return all.find((k) => k.pk === box.spk || k.pk === box.rpk);
  }
  const plain = new Map();
  async function openMsg(m) {
    if (plain.has(m.id)) return plain.get(m.id);
    let txt = '';
    if (m.box) {
      const k = keyFor(m.box);
      txt = k ? await C.open(k.jwk, m.box.spk === k.pk ? m.box.rpk : m.box.spk, m.box) : null;
    }
    plain.set(m.id, txt);
    return txt;
  }
  async function sealFor(user, text) {
    const enc = await C.seal(ek.jwk, user.pk, text);
    if (enc.c.length > 2800) return null;
    return enc;
  }

  // ---------- данные ----------
  async function loadFeed(more) {
    const before = more && S.posts.length ? S.posts[S.posts.length - 1].id : '';
    const j = await api('feed?tab=' + S.ftab + (before ? '&before=' + before : ''));
    if (!j.ok) { S.err = t('e_net'); return; }
    S.posts = more ? S.posts.concat(j.posts) : j.posts; S.more = j.more; S.err = ''; if (!more) S.newPosts = false;
  }
  async function loadChats() { const j = await api('chats'); if (!j.ok) return; S.chats = j.list; for (const c of S.chats) if (c.last && c.last.box) await openMsg(c.last); }
  async function openChat(id) {
    const j = await api('msgs?with=' + id);
    if (!j.ok) return Y.note(errText(j));
    S.chat = j.user; S.chatBlocked = j.blocked; S.msgs = j.list; S.tab = 'msgs'; S.ttl = j.ttl || 0; S.ttlBy = j.ttlBy || ''; S.safe = '';
    S.keySt = keyState(j.user, j.list.filter((m) => m.fr === j.user.id && m.box).map((m) => m.box.spk));
    for (const m of S.msgs) await openMsg(m);
    draw(); scrollChat();
    const c = S.chats.find((x) => x.user.id === id); if (c) c.unread = 0;
    poll(true);
  }
  async function openUser(id) {
    const j = await api('u/' + id);
    if (!j.ok) return Y.note(errText(j));
    S.user = j; draw(); scrollTo({ top: root.offsetTop - 80, behavior: 'smooth' });
  }
  async function poll(now) {
    clearTimeout(pollT);
    if (!S.on || document.hidden) return;
    if (!ready()) { pollT = setTimeout(() => poll(), 5000); return; }   // 16 дек: раньше после первого входа опрос не запускался до перезагрузки страницы
    if (!now) {
      const j = await api('poll?after=' + S.last + '&lang=' + encodeURIComponent(Y.lang ? Y.lang() : ''));
      if (j.ok) {
        const firstRun = !S.last;
        S.last = Math.max(S.last, ...j.msgs.map((m) => m.id), firstRun ? j.last || 0 : 0);
        const reqsChanged = S.reqs !== j.reqs && S.me;
        S.unread = j.unread; S.reqs = j.reqs;
        // 16 дек: новые посты и заявки — без перезагрузки (и с другого своего устройства)
        if (j.top && S.posts.length && j.top > S.posts[0].id && !S.newPosts) { S.newPosts = true; if (S.tab === 'feed' && !S.user && !S.chat) draw(); }
        if (reqsChanged) { await loadMe(); if (S.tab === 'friends' && !S.user && !S.chat) draw(); }
        let fresh = false;
        for (const m of j.msgs) {
          if (S.chat && (m.fr === S.chat.id || m.to === S.chat.id) && !S.msgs.some((x) => x.id === m.id)) { await openMsg(m); S.msgs.push(m); fresh = true; }
        }
        if (fresh) { drawChat(); scrollChat(); if (S.chat) { const id = S.chat.id; api('msgs?with=' + id).then((r) => { if (r.ok && S.chat && S.chat.id === id && (r.ttl || 0) !== S.ttl) { S.ttl = r.ttl || 0; S.ttlBy = r.ttlBy || ''; draw(); } }); } }
        else if (S.tab === 'msgs' && !S.chat && j.msgs.length && !firstRun) { await loadChats(); draw(); }
        badge();
      }
    }
    if (S.chat && S.msgs.some(gone)) { S.msgs = S.msgs.filter((m) => !gone(m)); drawChat(); }   // исчезающие — убрать с экрана в срок
    pollT = setTimeout(() => poll(), S.chat ? 4000 : S.tab === 'feed' || S.tab === 'msgs' || S.tab === 'friends' ? 10000 : 20000);
  }
  const gone = (m) => m.exp && m.exp <= Date.now();
  document.addEventListener('ynick', () => setTimeout(() => { if (!ready() && !S.busy) { S.err = ''; draw(); } }, 30));   // взяли предложенный ник — обновить экран входа
  document.addEventListener('visibilitychange', () => { if (!document.hidden && ek && ek.lock && ek.jwk && Date.now() - lastAct > (ek.auto || 15) * 60e3) lockNow(); if (!document.hidden && S.on) poll(); });
  function badge() {
    const n = S.unread + S.reqs;
    document.querySelectorAll('a[href="#social"]').forEach((a) => { a.dataset.n = n > 0 ? (n > 99 ? '99+' : String(n)) : ''; });
    const m = $('[data-tab="msgs"] i'), f = $('[data-tab="friends"] i');
    if (m) m.textContent = S.unread || ''; if (f) f.textContent = S.reqs || '';
    const r = $('[data-tab="adm"] i'); if (r) r.textContent = (S.me && S.me.reports) || '';
  }

  // ---------- вид ----------
  function draw() {
    if (!S.on) return;
    if (locked() && Y.acct() && ek.acc === Y.acct().id) return drawLock();
    if (!ready()) return drawJoin();
    if (S.showCode) return drawCode();
    if (goGabbo()) return;
    const tabs = ['feed', 'msgs', 'friends'].concat(window.YEcho ? ['echo'] : []).concat(['find', 'set']).concat(isAdm() ? ['adm'] : []).map((k) => '<button class="' + (S.tab === k && !S.user ? 'on' : '') + '" data-tab="' + k + '">' + t('t_' + k) + (k === 'msgs' || k === 'friends' || k === 'adm' ? '<i></i>' : '') + '</button>').join('');
    let body = '';
    if (S.user) body = userView();
    else if (S.tab === 'feed') body = feedView();
    else if (S.tab === 'msgs') body = S.chat ? chatView() : chatsView();
    else if (S.tab === 'friends') body = friendsView();
    else if (S.tab === 'find') body = findView();
    else if (S.tab === 'adm') body = admView();
    else if (S.tab === 'echo') body = '<div id="yecho"></div>';
    else body = setView();
    root.innerHTML = '<div class="sx-lock">' + esc(t('m_lock')) + '</div><div class="chips sx-tabs">' + tabs + '</div>' + (S.err ? '<p class="sx-err">' + esc(S.err) + '</p>' : '') + '<div class="sx-body">' + body + '</div>';
    badge();
    if (S.tab === 'echo' && !S.user && window.YEcho) { const el = $('#yecho'); if (el) YEcho.mount(el); }
    if (S.tab === 'msgs' && S.chat && !S.user) scrollChat();
  }
  // 18 дек: пришли из Gabbo за входом — после входа и PIN сразу обратно в Gabbo (только эта вкладка, не дольше 15 минут)
  function goGabbo() { let v = 0; try { v = +sessionStorage.getItem('yg_after') || 0; sessionStorage.removeItem('yg_after'); } catch (e) {} if (!v || Date.now() - v > 15 * 60e3) return false; location.hash = '#gabbo'; return true; }
  function drawJoin() {
    root.innerHTML = '<div class="sx-join pxc">' +
      '<p class="sx-anon">' + esc(t('sx_anon')) + '</p>' +
      (S.busy ? '<p class="sx-prog">' + esc(t('sx_working')) + '</p>' :
        // 16 дек: ник один на весь сайт — есть в пропуске, значит здесь просто «Начать» (поле только если ника ещё нет или он не прошёл)
        (Y.me.nick && !(Y.nickText && Y.nickText()) && !S.err ?
          '<p class="sx-me">' + esc(t('sx_as')) + ' <b>' + esc(Y.me.nick) + '</b> <a href="#library" class="sx-ch" data-gonick>' + esc(t('sx_chnick')) + '</a></p>' :
          '<label class="sx-l">' + esc(t('sx_nick')) + '<input id="sxnick" maxlength="20" autocomplete="off" value="' + esc(Y.me.nick || '') + '"></label><p class="sx-small">' + esc(t('nick_one')) + '</p>') +
        '<button class="btn btn-w" data-act="join">' + esc(t('sx_start')) + '</button>' +
        (S.err && !(Y.nickText && Y.nickText()) ? '<p class="sx-err">' + esc(S.err) + '</p>' : Y.nickText && Y.nickText() ? '<p class="sx-err sx-nickmsg">' + (Y.nickHtml ? Y.nickHtml() : esc(Y.nickText())) + '</p>' : '') +
        '<details class="sx-rest"><summary>' + esc(t('sx_have_code')) + '</summary><textarea id="sxcode" rows="3" placeholder="' + esc(t('sx_code_ph')) + '"></textarea><button class="btn btn-o" data-act="restore">' + esc(t('sx_restore')) + '</button></details>') +
      '<p class="sx-small">' + esc(t('st_limits')) + '</p></div>';
  }
  function drawLock() {
    const f = failOf();
    root.innerHTML = '<div class="sx-join pxc"><h3>🔒 ' + esc(t('pin_t')) + '</h3><p>' + esc(t('pin_text')) + '</p>' +
      '<form class="sx-send" data-form="unlock"><input id="sxpin" type="password" autocomplete="current-password" maxlength="64" placeholder="' + esc(t('pin_ph')) + '"><button class="btn btn-w">' + esc(t('pin_open')) + '</button></form>' +
      (S.err ? '<p class="sx-err">' + esc(S.err) + '</p>' : Date.now() < f.until ? '<p class="sx-err">' + esc(t('pin_wait').replace('%s', Math.ceil((f.until - Date.now()) / 1000))) + '</p>' : '') +
      '<details class="sx-rest"><summary>' + esc(t('pin_forgot')) + '</summary><p class="sx-small">' + esc(t('pin_forgot_t')) + '</p><textarea id="sxcode" rows="3" placeholder="' + esc(t('sx_code_ph')) + '"></textarea><button class="btn btn-o" data-act="restore">' + esc(t('sx_restore')) + '</button></details></div>';
    const i = $('#sxpin'); if (i) try { i.focus(); } catch (e) {}
  }
  function codeStr() { const a = Y.acct(); return C.backup(a.id, a.key, ek.jwk); }
  function drawCode() {
    root.innerHTML = '<div class="sx-join pxc"><h3>' + esc(t('sx_save_title')) + '</h3><p>' + esc(t('sx_save_text')) + '</p>' +
      '<textarea class="sx-code" readonly rows="4">' + esc(codeStr()) + '</textarea>' +
      '<div class="sx-row"><button class="btn btn-o" data-act="copy">' + esc(t('sx_copy')) + '</button><button class="btn btn-w" data-act="saved">' + esc(t('sx_saved')) + '</button></div></div>';
  }
  function postHtml(p) {
    return '<article class="sx-post pxc" data-post="' + p.id + '"><header><a data-user="' + p.by.id + '">' + ava(p.by) + '<b>' + nick(p.by) + '</b></a><time>' + esc(ago(p.ts)) + '</time>' +
      '<span class="sx-menu">' + (isAdm() && !p.mine ? '<button data-mod="hide" data-kind="post" data-ref="' + p.id + '">' + esc(t('adm_hide')) + '</button>' : '') + (p.mine ? '<button data-del="post" data-id="' + p.id + '">' + esc(t('f_del')) + '</button>' : '<button data-rep="post" data-id="' + p.id + '">' + esc(t('f_report')) + '</button>') + '</span></header>' +
      '<p>' + esc(p.text) + '</p><footer><button class="' + (p.liked ? 'on' : '') + '" data-like="' + p.id + '">♥ ' + (p.likes || 0) + '</button><button data-coms="' + p.id + '">💬 ' + (p.comments || 0) + '</button></footer><div class="sx-coms" hidden></div></article>';
  }
  function feedView() {
    return '<div class="sx-compose pxc"><textarea id="sxpost" maxlength="2000" rows="2" placeholder="' + esc(t('f_ph')) + '"></textarea><div class="sx-row"><small>' + esc(t('f_public')) + '</small><button class="btn btn-w" data-act="post">' + esc(t('f_post')) + '</button></div></div>' +
      '<div class="chips sx-sub"><button class="' + (S.ftab === 'all' ? 'on' : '') + '" data-ftab="all">' + esc(t('f_all')) + '</button><button class="' + (S.ftab === 'friends' ? 'on' : '') + '" data-ftab="friends">' + esc(t('f_fr')) + '</button></div>' +
      (S.newPosts ? '<button class="btn btn-w sx-fresh" data-act="fresh">↑ ' + esc(t('f_fresh')) + '</button>' : '') +
      (Y.newsCard ? Y.newsCard() : '') +
      (S.posts.length ? S.posts.map(postHtml).join('') : '<p class="sx-empty">' + esc(t('f_empty')) + '</p>') +
      (S.more ? '<button class="btn btn-o sx-more" data-act="more">' + esc(t('f_more')) + '</button>' : '');
  }
  function chatRow(c) {
    const last = c.last && !gone(c.last) ? (c.last.gift ? t('m_gift_got') + ' ' + esc(c.last.gift) : esc(plain.get(c.last.id) || '🔒')) : '';
    return '<button class="sx-chat" data-chat="' + c.user.id + '">' + ava(c.user) + '<span><b>' + nick(c.user) + '</b><small>' + last + '</small></span>' + (c.unread ? '<i>' + c.unread + '</i>' : '') + '<time>' + (c.last ? esc(ago(c.last.ts)) : '') + '</time></button>';
  }
  function chatsView() {
    const norm = S.chats.filter((c) => !c.req), req = S.chats.filter((c) => c.req);
    const adm = isAdm() ? '' : '<button class="btn btn-o sx-admw" data-act="admin">✉ ' + esc(t('st_admin_write')) + '</button>';
    if (!S.chats.length) return '<p class="sx-empty">' + esc(t('m_empty')) + '</p>' + adm;
    return norm.map(chatRow).join('') + (req.length ? '<h4 class="sx-h">' + esc(t('m_reqs')) + '</h4>' + req.map(chatRow).join('') : '') + adm;
  }
  function msgHtml(m) {
    const mine = m.fr !== S.chat.id, txt = plain.get(m.id);
    const body = (m.gift ? '<span class="sx-gift">' + esc(t('m_gift_got')) + ' ' + esc(itemName(m.gift)) + '</span>' : '') + (txt ? esc(txt) : txt === null ? '<em>' + esc(t('m_cant')) + '</em>' : '');
    const odd = !mine && m.box && !knownKey(S.chat.id, m.box.spk) ? ' <b class="sx-kw" title="' + esc(t('k_msg_warn')) + '">⚠</b>' : '';
    return '<div class="sx-msg ' + (mine ? 'me' : 'them') + '" data-mid="' + m.id + '"><p>' + body + '</p><small>' + esc(ago(m.ts)) + (m.exp ? ' ⏱' : '') + odd + (!mine ? ' · <button data-repmsg="' + m.id + '">' + esc(t('f_report')) + '</button>' : '') + '</small></div>';
  }
  function chatView() {
    const u = S.chat;
    const ttlSel = '<label class="sx-ttlsel" title="' + esc(t('ttl_tip')) + '">⏱ <select data-ttl>' + [0, 3600, 86400, 604800].map((v) => '<option value="' + v + '"' + (v === S.ttl ? ' selected' : '') + '>' + esc(t('ttl_' + v)) + '</option>').join('') + '</select></label>';
    const kbtn = '<button data-act="safety" class="' + (S.keySt === 'verified' ? 'sx-kok' : '') + '">' + (S.keySt === 'verified' ? '✓ ' + esc(t('k_verified')) : '🔒 ' + esc(t('k_code'))) + '</button>';
    const warn = S.keySt === 'changed' ? '<div class="sx-warn pxc"><b>⚠ ' + esc(t('k_changed_t')) + '</b><p>' + esc(t('k_changed')) + '</p>' + (myPins()[u.id] && myPins()[u.id].ok ? '<p><b>' + esc(t('k_changed_v')) + '</b></p>' : '') +
      '<div class="sx-row sx-wrap"><button class="btn btn-o" data-act="safety">🔒 ' + esc(t('k_code')) + '</button><button class="btn btn-o" data-act="keyok">' + esc(t('k_accept')) + '</button></div></div>' : '';
    const safe = S.safe ? '<div class="sx-safe pxc"><h4>' + esc(t('k_title')) + '</h4><p class="sx-num">' + esc(S.safe) + '</p><p class="sx-small">' + esc(t('k_how')) + '</p>' +
      (S.keySt === 'verified' ? '<p class="sx-small">✓ ' + esc(t('k_verified')) + '</p>' : S.keySt !== 'changed' ? '<button class="btn btn-o" data-act="verify">' + esc(t('k_mark')) + '</button>' : '') + '</div>' : '';
    const ttlNote = S.ttl ? '<p class="sx-small sx-ttl">⏱ ' + esc(t('ttl_on').replace('%s', t('ttl_' + S.ttl))) + (S.ttlBy && S.ttlBy === u.id ? ' · ' + esc(t('ttl_by_them')) : '') + '</p>' : '';
    return '<div class="sx-chathead"><button data-act="back">‹ ' + esc(t('back')) + '</button><a data-user="' + u.id + '">' + ava(u) + '<b>' + nick(u) + '</b>' + tag(u) + '</a>' +
      (u.gift ? '<button data-act="gift">🎁 ' + esc(t('m_gift')) + '</button>' : '') +
      (u.fr === 'ok' && !S.chatBlocked && S.keySt !== 'changed' && window.YCall && YCall.can() ? '<button data-act="call">📞 ' + esc(t('c_call')) + ' <small>' + esc(t('c_test')) + '</small></button>' : '') + '</div>' +
      '<div class="sx-row sx-wrap sx-chattools">' + kbtn + ttlSel + '</div>' + warn + safe + ttlNote +
      '<div class="sx-msgs" id="sxmsgs">' + S.msgs.filter((m) => !gone(m)).map(msgHtml).join('') + '</div>' +
      (S.chatBlocked ? '<p class="sx-empty">' + esc(t('e_blocked')) + '</p>' : S.keySt === 'changed' ? '<p class="sx-empty">' + esc(t('k_need_ok')) + '</p>' :
        '<form class="sx-send" data-form="send"><textarea id="sxmsg" rows="1" maxlength="1000" placeholder="' + esc(t('m_ph')) + '"></textarea><button class="btn btn-w">' + esc(t('m_send')) + '</button></form>') +
      '<div id="sxgift"></div>';
  }
  function drawChat() { const el = $('#sxmsgs'); if (el && S.chat) el.innerHTML = S.msgs.filter((m) => !gone(m)).map(msgHtml).join(''); }
  function scrollChat() { const el = $('#sxmsgs'); if (el) el.scrollTop = el.scrollHeight; }
  function personRow(u, extra) { return '<div class="sx-person">' + '<a data-user="' + u.id + '">' + ava(u) + '<b>' + nick(u) + '</b></a><span>' + (extra || '') + '</span></div>'; }
  function friendsView() {
    const m = S.me;
    let h = '';
    if (m.inReq.length) h += '<h4 class="sx-h">' + esc(t('fr_in')) + '</h4>' + m.inReq.map((u) => personRow(u, '<button class="btn btn-w" data-fr="accept" data-id="' + u.id + '">' + esc(t('fr_accept')) + '</button><button class="btn btn-o" data-fr="remove" data-id="' + u.id + '">' + esc(t('fr_no')) + '</button>')).join('');
    h += '<h4 class="sx-h">' + esc(t('fr_list')) + '</h4>' + (m.friends.length ? m.friends.map((u) => personRow(u, '<button class="btn btn-o" data-chat="' + u.id + '">' + esc(t('u_write')) + '</button>')).join('') : '<p class="sx-empty">' + esc(t('fr_none')) + '</p>');
    if (m.outReq.length) h += '<h4 class="sx-h">' + esc(t('fr_out')) + '</h4>' + m.outReq.map((u) => personRow(u, '')).join('');
    return h;
  }
  function findView() {
    return '<form class="sx-send" data-form="find"><input id="sxq" maxlength="20" value="' + esc(S.q) + '" placeholder="' + esc(t('s_ph')) + '"><button class="btn btn-w">' + esc(t('t_find')) + '</button></form>' +
      (S.q && !S.found.length ? '<p class="sx-empty">' + esc(t('s_none')) + '</p>' : S.found.filter((u) => !u.me).map((u) => personRow(u, frBtn(u))).join(''));
  }
  function frBtn(u) {
    if (u.fr === 'ok') return '<button class="btn btn-o" data-chat="' + u.id + '">' + esc(t('u_write')) + '</button>';
    if (u.fr === 'out') return '<span class="sx-small">' + esc(t('u_out')) + '</span>';
    if (u.fr === 'in') return '<button class="btn btn-w" data-fr="accept" data-id="' + u.id + '">' + esc(t('u_in')) + '</button>';
    return '<button class="btn btn-w" data-fr="add" data-id="' + u.id + '">' + esc(t('u_add')) + '</button>';
  }
  function userView() {
    const j = S.user, u = j.user;
    const acts = u.me ? '' : j.blocked ? (j.iBlocked ? '<button class="btn btn-o" data-blk="0" data-id="' + u.id + '">' + esc(t('u_unblock')) + '</button>' : '') :
      frBtn(u) + (u.fr !== 'ok' && u.pk ? '<button class="btn btn-o" data-chat="' + u.id + '">' + esc(t('u_write')) + '</button>' : '') +
      (u.fr === 'ok' ? '<button class="btn btn-o" data-fr="remove" data-id="' + u.id + '">' + esc(t('u_remove')) + '</button>' : '') +
      (u.tg ? '<a class="btn btn-o" target="_blank" rel="noopener noreferrer" href="https://t.me/' + encodeURIComponent(u.tg) + '">' + esc(t('g_tg')) + '</a>' : '') +
      '<button class="btn btn-o" data-rep="user" data-id="' + u.id + '">' + esc(t('f_report')) + '</button><button class="btn btn-o" data-blk="1" data-id="' + u.id + '">' + esc(t('u_block')) + '</button>';
    const modb = isAdm() && !u.me && !u.admin ? '<div class="sx-row sx-wrap sx-modrow"><b>' + esc(t('adm_badge')) + ':</b>' + (j.banned ? '<button class="btn btn-o" data-mod="unban" data-id="' + u.id + '">' + esc(t('adm_unban')) + '</button>' : [1, 7, 0].map((d) => '<button class="btn btn-o" data-mod="ban" data-days="' + d + '" data-id="' + u.id + '">' + esc(t(d === 1 ? 'adm_ban1' : d === 7 ? 'adm_ban7' : 'adm_banf')) + '</button>').join('')) + '</div>' : '';
    return '<button class="sx-backl" data-act="unuser">‹ ' + esc(t('back')) + '</button><div class="sx-prof pxc">' + ava(u) + '<div><h3>' + nick(u) + tag(u) + '</h3><small>' + j.friends + ' ' + esc(t('u_friends')) + ' · XP ' + (u.xp || 0) + '</small>' +
      (j.banned ? '<p class="sx-err">' + esc(t('u_banned')) + '</p>' : '') + (j.blocked ? '<p class="sx-small">' + esc(t('u_blocked')) + '</p>' : '') + '<div class="sx-row sx-wrap">' + acts +
      (u.me ? '<a class="btn btn-o" href="#library">' + esc(t('u_edit_lib')) + '</a>' : '') + '</div>' + modb + '</div></div>' + libView(j.lib) +
      (j.posts || []).map(postHtml).join('');
  }
  // 16 дек: игры и программы студии из «Библиотеки» этого человека — карточки те же, что в магазине (нажал — открылась игра)
  function libView(lib) {
    if (!lib || !Y.mini) return '';
    const cards = (lib.own || []).map((id) => Y.mini(id)).filter(Boolean);
    if (!cards.length) return '';
    return '<div class="sx-lib pxc"><h4 class="sx-h">' + esc(t('u_games')) + '</h4><div class="minis lib-list">' + cards.join('') + '</div></div>';
  }
  function setView() {
    const s = S.me.set;
    const ck = (id, on, label) => '<label class="sx-ck"><input type="checkbox" data-set="' + id + '"' + (on ? ' checked' : '') + '> ' + esc(label) + '</label>';
    return '<div class="sx-set pxc"><p class="sx-me">' + esc(t('sx_as')) + ' <b>' + esc(Y.me.nick || '—') + '</b> <a href="#library" class="sx-ch" data-gonick>' + esc(t('sx_chnick')) + '</a></p>' + ck('friendsOnly', s.friendsOnly, t('st_friends')) + ck('showGames', s.showGames !== false, t('st_games')) +
      '<button class="btn btn-o" data-act="showcode">' + esc(t('st_code')) + '</button>' +
      '<h4 class="sx-h">🔒 ' + esc(t('pin_h')) + '</h4>' + (ek.lock ?
        '<p class="sx-small">✓ ' + esc(t('pin_on')) + '</p><label class="sx-ck">' + esc(t('pin_auto')) + ' <select data-auto>' + [5, 15, 60].map((v) => '<option value="' + v + '"' + ((ek.auto || 15) === v ? ' selected' : '') + '>' + v + ' ' + esc(t('pin_min')) + '</option>').join('') + '</select></label>' +
        '<div class="sx-row sx-wrap"><button class="btn btn-o" data-act="locknow">' + esc(t('pin_lock')) + '</button><button class="btn btn-o" data-act="unpin">' + esc(t('pin_off')) + '</button></div>' :
        '<p class="sx-small">' + esc(t('pin_why')) + '</p><form class="sx-pinf" data-form="pin"><input id="sxp1" type="password" autocomplete="new-password" maxlength="64" placeholder="' + esc(t('pin_ph')) + '"><input id="sxp2" type="password" autocomplete="new-password" maxlength="64" placeholder="' + esc(t('pin_ph2')) + '"><button class="btn btn-w">' + esc(t('pin_put')) + '</button></form>') +
      (isAdm() ? '' : '<button class="btn btn-o" data-act="admin">✉ ' + esc(t('st_admin_write')) + '</button>') +
      '<p class="sx-small">' + esc(t('st_myid')) + ' <code>' + esc(S.me.me.id) + '</code></p>' +
      '<h4 class="sx-h">' + esc(t('st_tg_t')) + '</h4>' + (s.tg ? '<p class="sx-err">' + esc(t('st_tg_on')) + '</p>' + ck('notify', s.notify, t('st_notify')) + ck('showTg', s.showTg, t('st_showtg')) : '') +
      '<p class="sx-small">' + esc(t('st_tg_warn')) + '</p><p class="sx-small">' + esc(t('st_limits')) + '</p></div>';
  }
  // ---------- администратор ----------
  async function loadReports() { const j = await api('reports' + (S.admOld ? '?done=1' : '')); S.reports = j.ok ? j.list : []; if (!j.ok) S.err = errText(j); }
  function admView() {
    const L = S.reports || [];
    const head = '<p class="sx-small">' + esc(t('adm_note')) + '</p><div class="chips sx-sub"><button class="' + (!S.admOld ? 'on' : '') + '" data-admold="0">' + esc(t('adm_new')) + '</button><button class="' + (S.admOld ? 'on' : '') + '" data-admold="1">' + esc(t('adm_old')) + '</button></div>';
    if (!L.length) return head + '<p class="sx-empty">' + esc(t('adm_none')) + '</p>';
    return head + L.map((r) => {
      const canHide = r.kind !== 'user', b = (a, extra, label) => '<button class="btn btn-o" data-mod="' + a + '"' + extra + '>' + esc(label) + '</button>';
      const ref = ' data-kind="' + r.kind + '" data-ref="' + esc(r.ref) + '"', who = ' data-id="' + r.who.id + '"';
      return '<article class="sx-rep pxc"><header><b>' + esc(t('adm_k_' + r.kind)) + '</b> · ' + r.n + ' ' + esc(t('adm_n')) + ' · <time>' + esc(ago(r.ts)) + '</time></header>' +
        '<p>' + esc(t('adm_author')) + ': <a data-user="' + r.who.id + '">' + nick(r.who) + '</a>' + (r.ban ? ' <span class="sx-err">' + esc(t('u_banned')) + '</span>' : '') + '</p>' +
        (r.text ? '<blockquote>' + esc(r.text) + '</blockquote>' : r.kind === 'msg' ? '<p class="sx-small">' + esc(t('adm_notext')) + '</p>' : '') +
        (r.why ? '<p class="sx-small">' + esc(t('adm_why')) + ': ' + esc(r.why) + '</p>' : '') +
        '<div class="sx-row sx-wrap">' +
        (canHide ? b(r.hidden ? 'show' : 'hide', ref, t(r.hidden ? 'adm_show' : 'adm_hide')) : '') +
        (r.kind === 'echo' && r.eban ? b('eunban', who, t('adm_eunban')) : '') +
        (r.ban ? b('unban', who, t('adm_unban')) : b('ban', who + ' data-days="1"', t('adm_ban1')) + b('ban', who + ' data-days="7"', t('adm_ban7')) + b('ban', who + ' data-days="0"', t('adm_banf'))) +
        '<button class="btn btn-o" data-chat="' + r.who.id + '">✉ ' + esc(t('adm_w_author')) + '</button>' +
        (r.by && r.by.id !== r.who.id ? '<button class="btn btn-o" data-chat="' + r.by.id + '">✉ ' + esc(t('adm_w_by')) + '</button>' : '') +
        b(S.admOld ? 'undone' : 'done', ref, t(S.admOld ? 'adm_undone' : 'adm_done')) + '</div></article>';
    }).join('');
  }
  async function mod(el) {
    const a = el.dataset.mod, body = { act: a };
    if (a === 'ban' || a === 'unban' || a === 'eunban') { body.id = el.dataset.id; if (a === 'ban') { body.days = +el.dataset.days || 0; if (!confirm(t('adm_sure'))) return; } }
    else { body.kind = el.dataset.kind; body.ref = el.dataset.ref; }
    const j = await api('mod', 'POST', body);
    if (!j.ok) return Y.note(errText(j));
    Y.note(t('adm_ok'));
    if (a === 'hide' && body.kind === 'post') S.posts = S.posts.filter((p) => String(p.id) !== String(body.ref));
    await loadMe();
    if (S.user) return openUser(S.user.user.id);
    if (S.tab === 'adm') await loadReports();
    draw();
  }
  async function writeAdmin() {
    const j = await api('admin');
    if (!j.ok || !j.list.length) return Y.note(t('adm_noone'));
    return openChat(j.list[0].id);
  }

  const itemName = (k) => t('i_' + k) || k;
  async function giftBox() {
    const box = $('#sxgift'); if (!box) return;
    if (!S.shop) { const j = await Y.api('shop').catch(() => null); S.shop = (j && j.shop) || {}; }
    const now = Date.now(), list = Object.keys(S.shop).filter((k) => !S.shop[k].until || now < Date.parse(S.shop[k].until + 'T23:59:59Z'));
    box.innerHTML = '<div class="sx-gifts pxc"><h4>' + esc(t('g_title')) + '</h4><p class="sx-small">' + esc(t('g_note')) + '</p><div class="sx-glist">' +
      list.map((k) => '<button data-give="' + k + '">' + esc(itemName(k)) + ' <b>★' + S.shop[k].price + '</b></button>').join('') + '</div></div>';
  }

  // ---------- действия ----------
  async function act(fn) { if (S.busy) return; S.busy = true; try { await fn(); } catch (e) { if (window.console) console.error('social', e); Y.note(t('e_net')); } finally { S.busy = false; } }
  async function sendMsg(text) {
    const u = S.chat; text = String(text || '').trim(); if (!text) return;
    if (S.keySt === 'changed') return Y.note(t('k_need_ok'));
    let enc = await sealFor(u, text); if (!enc) return Y.note(t('m_long'));
    let j = await api('msgs', 'POST', { to: u.id, rpk: u.pk, box: enc });
    if (!j.ok && j.err === 'newkey') {   // сервер говорит «у человека новый ключ» — не шифруем молча, а спрашиваем (иначе так можно подменить ключ)
      u.pk = j.pk; S.keySt = keyState(u); S.safe = '';
      if (S.keySt === 'changed') { draw(); return Y.note(t('k_changed_t')); }
      enc = await sealFor(u, text); j = await api('msgs', 'POST', { to: u.id, rpk: u.pk, box: enc });
    }
    if (!j.ok) return Y.note(errText(j));
    plain.set(j.msg.id, text); S.msgs.push(j.msg); S.last = Math.max(S.last, j.msg.id);
    const ta = $('#sxmsg'); if (ta) ta.value = '';
    drawChat(); scrollChat();
  }
  async function reportIt(kind, id) {
    const why = prompt(t('r_why') + (kind === 'msg' ? '\n' + t('r_msg') : ''), '');
    if (why === null) return;
    const body = { kind, ref: String(id), why };
    if (kind === 'msg') { const m = S.msgs.find((x) => String(x.id) === String(id)); const k = m && keyFor(m.box); if (!k) return; body.k = await C.msgKey(k.jwk, m.box.spk === k.pk ? m.box.rpk : m.box.spk, m.box); }
    const j = await api('report', 'POST', body);
    Y.note(j.ok ? t('r_done') : errText(j));
  }
  root.addEventListener('click', (e) => act(async () => {
    const g = (s) => e.target.closest(s);
    let el;
    if ((el = g('[data-act]'))) {
      const a = el.dataset.act;
      if (a === 'join') return join($('#sxnick') ? $('#sxnick').value : Y.me.nick);
      if (a === 'restore') return restore($('#sxcode') && $('#sxcode').value);
      if (a === 'copy') { const ta = $('.sx-code'); ta.select(); try { await navigator.clipboard.writeText(ta.value); } catch (x) { document.execCommand && document.execCommand('copy'); } return Y.note(t('sx_copied')); }
      if (a === 'saved') { S.showCode = false; S.tab = 'feed'; await loadFeed(); return draw(); }
      if (a === 'showcode') { S.showCode = true; return draw(); }
      if (a === 'post') {
        const v = ($('#sxpost').value || '').trim(); if (!v) return;
        const j = await api('post', 'POST', { text: v }); if (!j.ok) return Y.note(errText(j));
        S.posts.unshift(j.post); return draw();
      }
      if (a === 'more') { await loadFeed(true); return draw(); }
      if (a === 'call') { if (window.YCall && S.chat) YCall.start(S.chat); return; }
      if (a === 'fresh') { S.newPosts = false; await loadFeed(); draw(); return root.scrollIntoView({ behavior: 'smooth' }); }
      if (a === 'back') { S.chat = null; await loadChats(); return draw(); }
      if (a === 'unuser') { S.user = null; return draw(); }
      if (a === 'gift') return giftBox();
      if (a === 'admin') return writeAdmin();
      if (a === 'safety') { S.safe = S.safe ? '' : await C.safety(ek.pk, S.chat.pk); return draw(); }
      if (a === 'verify') { const p = myPins()[S.chat.id]; if (p && p.pk === S.chat.pk && confirm(t('k_sure'))) { p.ok = true; savePins(); S.keySt = 'verified'; } return draw(); }
      if (a === 'keyok') { if (!confirm(t('k_accept_sure'))) return; acceptKey(S.chat); S.keySt = 'same'; S.safe = await C.safety(ek.pk, S.chat.pk); return draw(); }
      if (a === 'locknow') return lockNow();
      if (a === 'unpin') { if (!confirm(t('pin_off_sure'))) return; delete ek.lock; delete ek.auto; pinK = null; await saveEk(); Y.note(t('pin_off_done')); return draw(); }
    }
    if ((el = g('[data-tab]'))) { if (el.dataset.tab === 'echo') { location.hash = '#gabbo'; return; } if (el.dataset.tab !== 'echo' && window.YEcho && YEcho.active()) YEcho.leave(); S.tab = el.dataset.tab; S.user = null; S.chat = null; S.err = '';
      if (S.tab === 'feed') await loadFeed(); else if (S.tab === 'msgs') await loadChats(); else if (S.tab === 'friends' || S.tab === 'set') await loadMe(); else if (S.tab === 'adm') { await loadMe(); await loadReports(); }
      return draw(); }
    if ((el = g('[data-mod]'))) return mod(el);
    if ((el = g('[data-admold]'))) { S.admOld = el.dataset.admold === '1'; await loadReports(); return draw(); }
    if ((el = g('[data-ftab]'))) { S.ftab = el.dataset.ftab; await loadFeed(); return draw(); }
    if ((el = g('[data-chat]'))) { S.user = null; return openChat(el.dataset.chat); }
    if ((el = g('[data-user]'))) return openUser(el.dataset.user);
    if ((el = g('[data-fr]'))) {
      const j = await api('friend', 'POST', { id: el.dataset.id, act: el.dataset.fr }); if (!j.ok) return Y.note(errText(j));
      await loadMe(); if (S.user) await openUser(S.user.user.id); else if (S.tab === 'find') { const r = await api('find?q=' + encodeURIComponent(S.q)); if (r.ok) S.found = r.list; }
      return draw();
    }
    if ((el = g('[data-blk]'))) {
      if (el.dataset.blk === '1' && !confirm(t('sure_block'))) return;
      await api('block', 'POST', { id: el.dataset.id, on: el.dataset.blk === '1' }); await loadMe(); return openUser(el.dataset.id);
    }
    if ((el = g('[data-like]'))) {
      const p = S.posts.concat((S.user && S.user.posts) || []).find((x) => String(x.id) === el.dataset.like); if (!p) return;
      const j = await api('like', 'POST', { post: p.id, on: !p.liked }); if (!j.ok) return Y.note(errText(j));
      p.liked = j.liked; p.likes = j.likes; el.className = p.liked ? 'on' : ''; el.textContent = '♥ ' + p.likes; return;
    }
    if ((el = g('[data-coms]'))) {
      const box = el.closest('.sx-post').querySelector('.sx-coms');
      if (!box.hidden) { box.hidden = true; return; }
      const j = await api('comments?post=' + el.dataset.coms); if (!j.ok) return Y.note(errText(j));
      box.innerHTML = j.list.map((c) => '<div class="sx-com"><a data-user="' + c.by.id + '"><b>' + nick(c.by) + '</b></a> ' + esc(c.text) + (c.mine ? ' <button data-del="comment" data-id="' + c.id + '">×</button>' : ' <button data-rep="comment" data-id="' + c.id + '">!</button>') + '</div>').join('') +
        '<form class="sx-send" data-form="com" data-post="' + el.dataset.coms + '"><input maxlength="500" placeholder="' + esc(t('f_com_ph')) + '"><button class="btn btn-o">↵</button></form>';
      box.hidden = false; return;
    }
    if ((el = g('[data-del]'))) {
      if (!confirm(t('sure_del'))) return;
      const j = await api('del', 'POST', { kind: el.dataset.del, id: el.dataset.id });
      if (j.ok) { if (el.dataset.del === 'post') { S.posts = S.posts.filter((p) => String(p.id) !== el.dataset.id); draw(); } else el.closest('.sx-com').remove(); }
      return;
    }
    if ((el = g('[data-rep]'))) return reportIt(el.dataset.rep, el.dataset.id);
    if ((el = g('[data-repmsg]'))) return reportIt('msg', el.dataset.repmsg);
    if ((el = g('[data-give]'))) {
      const u = S.chat; if (S.keySt === 'changed') return Y.note(t('k_need_ok'));
      const note = prompt(t('m_ph'), '') || '';
      const body = { to: u.id, item: el.dataset.give };
      if (note.trim()) { const enc = await sealFor(u, note.trim()); if (enc) { body.box = enc; body.rpk = u.pk; } }
      const j = await api('gift', 'POST', body);
      if (!j.ok) return Y.note(errText(j));
      if (body.box) plain.set(j.msg.id, note.trim());
      S.msgs.push(j.msg); $('#sxgift').innerHTML = ''; drawChat(); scrollChat(); Y.note(t('g_done'));
    }
  }));
  root.addEventListener('change', (e) => act(async () => {
    const tl = e.target.closest('[data-ttl]');
    if (tl && S.chat) { const j = await api('ttl', 'POST', { with: S.chat.id, ttl: +tl.value }); if (j.ok) { S.ttl = j.ttl; S.ttlBy = j.ttlBy; } else Y.note(errText(j)); return draw(); }
    const au = e.target.closest('[data-auto]');
    if (au && ek && ek.lock) { ek.auto = +au.value || 15; await saveEk(); return Y.note(t('pin_auto_ok')); }
    const el = e.target.closest('[data-set]'); if (!el) return;
    const j = await api('set', 'POST', { [el.dataset.set]: el.checked });
    if (j.ok) S.me.set = Object.assign(S.me.set, j.set); else { el.checked = !el.checked; Y.note(errText(j)); }
  }));
  root.addEventListener('submit', (e) => act(async () => {
    const f = e.target.closest('form'); if (!f) return; e.preventDefault();
    if (f.dataset.form === 'send') return sendMsg($('#sxmsg').value);
    if (f.dataset.form === 'unlock') return unlock($('#sxpin').value);
    if (f.dataset.form === 'pin') return setPin($('#sxp1').value, $('#sxp2').value);
    if (f.dataset.form === 'find') { S.q = ($('#sxq').value || '').trim(); const j = await api('find?q=' + encodeURIComponent(S.q)); S.found = j.ok ? j.list : []; return draw(); }
    if (f.dataset.form === 'com') {
      const inp = f.querySelector('input'), v = (inp.value || '').trim(); if (!v) return;
      const j = await api('comment', 'POST', { post: f.dataset.post, text: v }); if (!j.ok) return Y.note(errText(j));
      inp.value = ''; f.insertAdjacentHTML('beforebegin', '<div class="sx-com"><b>' + nick(j.comment.by) + '</b> ' + esc(j.comment.text) + '</div>');
    }
  }));
  root.addEventListener('keydown', (e) => { if (e.key === 'Enter' && !e.shiftKey && e.target.id === 'sxmsg') { e.preventDefault(); act(() => sendMsg(e.target.value)); } });

  // ---------- вход в раздел ----------
  async function show(on) {
    S.on = on;
    if (!on) { clearTimeout(pollT); if (window.YEcho && YEcho.active() && document.body.dataset.page !== 'gabbo') YEcho.leave(); return; }   // ушли из «Друзей» — «Эхо» и микрофон выключаются
    if (ek && ek.lock && ek.jwk && Date.now() - lastAct > (ek.auto || 15) * 60e3) lockNow();
    if (!locked()) touch();
    if (!S.me) { root.innerHTML = '<p class="sx-small">…</p>'; await loadMe(); }
    if (ready() && !S.posts.length && S.tab === 'feed') await loadFeed();
    draw(); poll();
  }
  // 16 дек: для звонков (call.js) — готов ли ключ, тот ли ключ у собеседника
  const callCtx = () => ({ ready: ready(), jwk: ek && ek.jwk, keyOk: (u) => keyState(u) !== 'changed', peer: async (id) => { const j = await api('u/' + id); return j.ok ? j.user : null; } });
  // prep: для страницы Gabbo — подгрузить свой профиль, если вход уже есть, и сказать, готов ли вход (аккаунт + ключ + PIN)
  const prep = async () => { if (!S.me && Y.acct()) { try { await loadMe(); } catch (e) {} } return ready(); };
  window.YSocial = { show, callCtx, prep, openChatWith: (id) => { S.user = null; S.tab = 'msgs'; return openChat(id); }, openMe: async () => { if (!S.me) await loadMe(); if (S.me && S.me.me && ready()) openUser(S.me.me.id); } };
  // счётчик непрочитанных на вкладке — и вне раздела, но редко (раз в минуту) и только если человек уже в «Друзьях»
  setInterval(async () => { if (S.on || document.hidden || !ek || !Y.acct() || ek.acc !== Y.acct().id) return; const j = await api('poll?after=' + (S.last || '999999999999') + '&lang=' + encodeURIComponent(Y.lang ? Y.lang() : '')); if (j.ok) { S.unread = j.unread; S.reqs = j.reqs; badge(); } }, 60000);
})();
// app.js уже открыл раздел до загрузки этого файла (#social в адресе) — показать
if (location.hash === '#social' && window.YSocial) window.YSocial.show(true);
