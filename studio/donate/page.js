/* Страница доната. Способы: звёзды (окно оплаты Telegram поверх страницы или сразу из браузера, чат с ботом не нужен),
   PayPal и карта, банка Monobank, криптовалюта. О приходе денег страница узнаёт у сервера, верить себе она не умеет. */
(function () {
  'use strict';
  const $ = (id) => document.getElementById(id), qs = new URLSearchParams(location.search), I = DonI18n;
  const mem = (k, v) => { try { return v === undefined ? localStorage.getItem(k) : v === null ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch (e) { return null; } };
  const guess = () => { for (const l of navigator.languages || [navigator.language || 'en']) { const c = l.slice(0, 2).toLowerCase(); if (I.T[c]) return c; if (['be', 'kk', 'ky', 'uz', 'tg', 'hy', 'az'].includes(c)) return 'ru'; } return 'en'; };
  let lang = I.T[qs.get('lang')] ? qs.get('lang') : I.T[mem('don_lang')] ? mem('don_lang') : guess();
  let info = null, M = [{ id: 'stars', min: 50, max: 10000 }], way = 'stars', pick = { paypal: '', mono: 'UAH', card: 'UAH', crypto: 'usdt_trc20' }, amt = 100, cur = null, tg = null, state = 'form', busy = false, errKey = '', drawn = '';
  const t = (k, v) => I.get(lang, k).replace(/\{(\w)\}/g, (m, x) => (v && v[x] != null ? v[x] : m)), S = (a, c) => Don.sum({ amt: a, cur: c }, lang);
  const phone = /android|iphone|ipad|ipod/i.test(navigator.userAgent) || (navigator.maxTouchPoints > 1 && /mac/i.test(navigator.platform || ''));

  /* внутри Telegram подключаем его библиотеку: она умеет показать окно оплаты поверх страницы */
  const ready = /tgWebApp(Data|Platform|Version)/.test(location.hash) ? new Promise((res) => {
    const s = document.createElement('script'); s.src = 'https://telegram.org/js/telegram-web-app.js'; s.onerror = res; setTimeout(res, 6000);
    s.onload = () => { const w = window.Telegram && Telegram.WebApp; if (w && w.openInvoice && w.isVersionAtLeast && w.isVersionAtLeast('6.1')) { tg = w; try { w.ready(); w.expand(); } catch (e) {} } res(); };
    document.head.appendChild(s);
  }) : Promise.resolve();

  /* ---------- выбранный способ: валюта, курс, пределы, готовые суммы ---------- */
  const W = () => M.find((x) => x.id === way) || M[0];
  function sel() {
    const w = W(); if (w.id === 'stars') return { cur: 'XTR', r: 0.013, min: w.min, max: w.max, whole: true, set: [50, 100, 250, 500, 1000].filter((a) => a >= w.min) };
    const c = w.id === 'crypto' ? { c: 'USD', r: 1 } : w.curs.find((x) => x.c === pick[w.id]) || w.curs[0];
    // «круглые» суммы в любой валюте: 1-2-5, 10-20-50, …
    const nice = (v) => { const p = Math.pow(10, Math.floor(Math.log10(v))), k = v / p; return (k < 1.5 ? 1 : k < 3.5 ? 2 : k < 7.5 ? 5 : 10) * p; };
    const lo = w.minUsd / c.r, min = c.whole || lo > 20 ? Math.ceil(lo) : Math.ceil(lo * 100) / 100;
    return { cur: c.c, r: c.r, whole: c.whole, min, max: Math.floor(w.maxUsd / c.r), set: [...new Set([2, 5, 10, 25, 50].map((u) => Math.max(nice(u / c.r), 1)))].filter((a) => a >= min) };
  }
  const coin = () => { const w = W(); return w.coins && (w.coins.find((x) => x.id === pick.crypto) || w.coins[0]); };

  /* ---------- звезда наверху: растёт вместе с суммой ---------- */
  const star = new DonFX.Star($('cv')), calm = matchMedia('(prefers-reduced-motion: reduce)').matches; let party = false;
  if (calm) star.still(1, 0); else { let last = 0; const loop = (n) => { requestAnimationFrame(loop); if (party || document.hidden || n - last < 15) return; last = n; star.still(DonFX.tier(amt * sel().r), n / 1000); }; requestAnimationFrame(loop); }

  function lists() {
    if (!info) return;
    const fill = (ul, a, msg) => { ul.textContent = ''; a.forEach((d) => { const li = Don.el('li'); li.append(Don.el('b', d.name || t('anon')), Don.put(Don.el('span'), Don.sum(d, lang))); if (msg && d.msg) li.append(Don.el('p', d.msg)); ul.append(li); }); };
    fill($('topl'), info.top, false); $('topb').hidden = !info.top.length; fill($('last'), info.last, true); $('none').hidden = !!info.last.length;
    const g = info.goal; $('goal').hidden = !g; if (g) { $('gt').textContent = g.title || t('goal'); Don.put($('gn'), S(g.have, g.cur) + ' / ' + S(g.need, g.cur)); $('gb').style.width = Math.min(100, g.have / g.need * 100) + '%'; }
  }
  /* кнопки способов, валют и сумм пересобираем, только когда меняется их набор */
  function build() {
    const s = sel(), w = W(), sig = [lang, way, pick[way], M.map((x) => x.id), s.set].join('|'); if (sig === drawn) return; drawn = sig;
    $('ways').textContent = ''; $('ways').hidden = M.length < 2;
    M.forEach((x) => { const b = Don.el('button', t({ stars: 'mStars', paypal: 'mCard', mono: 'mMono', card: 'mBank', crypto: 'mCrypto' }[x.id])); b.type = 'button'; b.dataset.w = x.id; b.onclick = () => { if (way === x.id) return; way = x.id; mem('don_way', way); errKey = ''; preset(); draw(); }; $('ways').append(b); });
    const o = w.id === 'crypto' ? w.coins.map((c) => [c.id, c.sym + ' · ' + c.net]) : w.id === 'paypal' ? w.curs.map((c) => { let n = c.c; try { n = c.c + ' · ' + new Intl.DisplayNames([lang], { type: 'currency' }).of(c.c); } catch (e) {} return [c.c, n]; }) : [];
    $('pick').hidden = !o.length; $('pickl').textContent = t(w.id === 'crypto' ? 'coin' : 'cur'); $('cur').textContent = '';
    o.forEach(([v, n]) => { const e = Don.el('option', n); e.value = v; $('cur').append(e); }); if (o.length) $('cur').value = w.id === 'crypto' ? coin().id : s.cur;
    $('amts').textContent = ''; $('amts').style.gridTemplateColumns = 'repeat(' + (s.set.some((a) => a.toLocaleString(lang).length > 5) ? 3 : s.set.length) + ', minmax(0, 1fr))';
    s.set.forEach((a) => { const b = Don.el('button', a.toLocaleString(lang)); b.type = 'button'; b.dataset.a = a; b.onclick = () => { amt = a; $('num').value = a; errKey = ''; draw(); }; $('amts').append(b); });
  }
  function preset() { const s = sel(); amt = s.set[Math.min(1, s.set.length - 1)]; $('num').value = amt; }
  function draw() {
    build(); const s = sel(), w = W(), n = { n: S(amt, s.cur) };
    document.documentElement.lang = lang; document.title = t('title');
    document.querySelectorAll('[data-t]').forEach((e) => { e.textContent = t(e.dataset.t); }); document.querySelectorAll('[data-p]').forEach((e) => { e.placeholder = t(e.dataset.p); });
    $('ways').querySelectorAll('button').forEach((b) => { const on = b.dataset.w === w.id; b.classList.toggle('on', on); b.setAttribute('aria-pressed', on); });
    $('amts').querySelectorAll('button').forEach((b) => { const on = +b.dataset.a === amt; b.classList.toggle('on', on); b.setAttribute('aria-pressed', on); });
    $('suml').textContent = w.id === 'stars' ? t('amount') : t('sum') + ', ' + (w.id === 'crypto' ? 'USD' : s.cur); $('num').setAttribute('aria-label', $('suml').textContent); $('num').inputMode = s.whole ? 'numeric' : 'decimal';
    const c = coin(); $('hint').hidden = w.id === 'stars'; Don.put($('hint'), w.id === 'crypto' ? '≈ ' + S(amt / c.r, c.sym) : w.id === 'stars' ? '' : t(w.id === 'mono' ? 'monoD' : w.id === 'card' ? 'bankD' : 'ppD'));
    Don.put($('go'), t('go', n)); $('cnt').textContent = Array.from($('msg').value).length + '/200';
    $('err').hidden = !errKey; Don.put($('err'), errKey ? t(errKey, { m: S(s.min, s.cur), x: S(s.max, s.cur) }) : '');
    $('form').hidden = state !== 'form'; $('pay').hidden = state === 'form';
    if (state !== 'form') {
      const ok = state === 'ok', k = { n: S(cur.amt, cur.cur) }, cry = !!cur.to, st = cur.m === 'stars';
      $('pt').textContent = t(ok ? 'okT' : cry ? 'cryT' : 'payT'); Don.put($('pd'), ok ? t('okD', k) : cry ? '' : t(!st ? (cur.m === 'mono' ? 'monoD' : cur.code ? 'bankP' : 'ppD') : phone || tg ? 'payD' : 'scan', k)); $('pd').hidden = !$('pd').textContent;
      $('cry').hidden = !cry || ok; if (cry) { $('c_a').textContent = cur.amount + ' ' + cur.sym; $('c_a').dataset.v = cur.amount; $('c_t').textContent = $('c_t').dataset.v = cur.to; $('c_n').textContent = t('netw', { x: cur.net }); }
      const hb = !!cur.code && !ok; $('hnd').hidden = !hb; $('sent').hidden = !hb || !!cur.sent; $('sent').textContent = t('iPaid'); if (hb) $('h_c').textContent = $('h_c').dataset.v = cur.code;
      if (cry || hb) $('pay').querySelectorAll('[data-cp]').forEach((b) => { if (!b.dataset.ok) b.textContent = t('copy'); });
      $('qr').hidden = ok || !$('qr').firstChild || (!cry && (phone || !!tg)); $('open').hidden = ok || (cry && !cur.link); Don.put($('open'), cry ? t('wallet') : t(st ? 'open' : 'toPay', k)); $('open').href = cur.url || cur.link || '#';
      if (ok || !st) $('alt').hidden = true; $('alt').textContent = t('alt'); $('alt').href = cur.url || '#'; $('wait').hidden = ok || (hb && !cur.sent); $('wait').textContent = t(cry ? 'cryWait' : hb ? 'bankW' : 'wait'); $('back').textContent = t(ok ? 'again' : 'back');
    }
    lists();
  }
  async function load() {
    const j = await Don.api('page'); if (!j.ok) return;
    const first = !info; info = j; M = j.methods; if (!M.some((x) => x.id === way)) { way = M[0].id; preset(); }
    if (first && !drawnByUser) { const s = mem('don_way'), q = qs.get('m'); if (!tg && M.some((x) => x.id === (q || s))) way = q || s; const pc = mem('don_cur'); const pp = M.find((x) => x.id === 'paypal'); if (pp) pick.paypal = pp.curs.some((c) => c.c === pc) ? pc : { uk: 'USD', pl: 'PLN', de: 'EUR', fr: 'EUR', es: 'EUR', it: 'EUR', ja: 'JPY' }[lang] || 'USD'; if (way !== 'stars' || !want) preset(); }
    draw();
  }
  let drawnByUser = false;

  function setCur(c) { cur = c; try { if (c) sessionStorage.setItem('don_pay', JSON.stringify(c)); else sessionStorage.removeItem('don_pay'); } catch (e) {} }
  async function qr(c) {
    const st = c.m === 'stars'; $('qr').textContent = ''; if (st ? phone || tg : !c.to) return;
    if (!window.qrcode) await new Promise((r) => { const s = document.createElement('script'); s.src = '../qrcode.js?v=1'; s.onload = s.onerror = r; document.head.appendChild(s); });
    if (window.qrcode && cur === c) { const q = window.qrcode(0, 'M'); q.addData(st ? c.url : c.link || c.to); q.make(); $('qr').innerHTML = q.createSvgTag({ cellSize: 4, margin: 0, scalable: true }); draw(); }
  }
  /* открыть оплату: звёзды — окно Telegram, крипта — кошелёк, остальное — страница PayPal или банки */
  function openPay() {
    if (!cur) return;
    if (cur.to) { if (cur.link) location.href = cur.link; return; }
    if (cur.code) { if (tg && tg.openLink) tg.openLink(cur.url); else window.open(cur.url, '_blank', 'noopener'); return; }
    if (cur.m !== 'stars') { if (tg && tg.openLink) tg.openLink(cur.url); else location.href = cur.url; return; }
    if (tg) { try { tg.openInvoice(cur.url, (st) => { if (st === 'paid') check(true); }); return; } catch (e) { tg = null; } }
    const m = /t\.me\/(?:\$|invoice\/)([\w-]+)/.exec(cur.url);
    if (!m) { window.open(cur.url, '_blank', 'noopener'); return; }
    location.href = 'tg://invoice?slug=' + m[1];      // сразу окно оплаты, без страницы t.me
    setTimeout(() => { if (state === 'pay' && !document.hidden) { $('alt').hidden = false; } }, 1500);
  }
  function thanks(j) {
    if (state === 'ok') return; state = 'ok'; if (j && j.amt) { cur.amt = j.amt; cur.cur = j.cur; } draw(); scrollTo({ top: 0, behavior: calm ? 'auto' : 'smooth' });
    const m = M.map((x) => (x.curs || []).concat((x.coins || []).map((c) => ({ c: c.sym, r: c.r })))).flat().find((x) => x.c === cur.cur), T = DonFX.tier(cur.amt * (cur.cur === 'XTR' ? 0.013 : m ? m.r : 1)); try { sessionStorage.removeItem('don_pay'); } catch (e) {}
    DonFX.sound(T, 45); if (!calm) { party = true; star.play(T, 6).then(() => { party = false; }); }
    load();
  }
  let timer = 0;
  async function check(sure) {
    clearTimeout(timer); if (state !== 'pay' || !cur) return;
    const id = cur.id, j = document.hidden && !sure ? { ok: false, err: 'net' } : await Don.api('st?id=' + encodeURIComponent(id));
    if (state !== 'pay' || !cur || cur.id !== id) return;
    if (j.ok && j.paid) return thanks(j);
    if (j.err === 'gone') { setCur(null); state = 'form'; return draw(); }
    clearTimeout(timer); timer = setTimeout(check, cur.m === 'stars' ? (sure === true ? 800 : 2500) : 5000);
  }
  document.addEventListener('visibilitychange', () => { if (!document.hidden) check(true); });

  $('form').onsubmit = async (e) => {
    e.preventDefault(); if (busy) return;
    const s = sel(), n = Number($('num').value); if (!(n > 0) || (s.whole && !Number.isInteger(n)) || n < s.min || n > s.max) { errKey = 'eAmt'; draw(); $('num').focus(); return; }
    busy = true; $('go').disabled = true; errKey = ''; draw(); DonFX.audio();
    await ready;
    const c = coin(), j = await Don.api('new', { body: { m: W().id, amt: n, cur: s.cur, coin: c && c.id, name: $('name').value, msg: $('msg').value, lang, hp: $('hp').value } });
    busy = false; $('go').disabled = false;
    if (!j.ok) { if (j.err === 'method') load(); errKey = j.err === 'amount' ? 'eAmt' : j.err === 'slow' ? 'eSlow' : 'eNet'; return draw(); }
    mem('don_name', $('name').value); setCur(j); state = 'pay'; $('alt').hidden = true; draw(); qr(cur);
    if (j.m === 'stars' ? tg || phone : !j.to && !j.code) openPay(); $('pay').scrollIntoView({ block: phone ? 'start' : 'center' }); check();
  };
  $('open').onclick = (e) => { e.preventDefault(); openPay(); };
  $('pay').querySelectorAll('[data-cp]').forEach((b) => { b.onclick = async () => { if (await Don.copy($(b.dataset.cp).dataset.v)) { b.dataset.ok = 1; b.textContent = t('copied'); setTimeout(() => { delete b.dataset.ok; b.textContent = t('copy'); }, 1800); } }; });
  $('sent').onclick = async () => { $('sent').disabled = true; const c = cur, j = await Don.api('sent', { body: { id: c.id } }); $('sent').disabled = false; if (cur !== c) return; if (j.ok) { c.sent = 1; setCur(c); $('errp').hidden = true; } else { $('errp').hidden = false; $('errp').textContent = t(j.err === 'slow' ? 'eSlow' : 'eNet'); } draw(); };
  $('back').onclick = () => { clearTimeout(timer); if (state === 'ok') $('msg').value = ''; setCur(null); state = 'form'; draw(); };
  $('num').oninput = () => { const v = Number($('num').value); if (v > 0) amt = Math.min(v, sel().max); errKey = ''; draw(); };
  $('cur').onchange = () => { pick[W().id] = $('cur').value; if (W().id === 'paypal') mem('don_cur', $('cur').value); errKey = ''; if (W().id === 'paypal') preset(); draw(); };
  $('form').addEventListener('pointerdown', () => { drawnByUser = true; }, { once: true });
  $('msg').oninput = draw;
  for (const l in I.NAMES) { const o = Don.el('option', I.NAMES[l]); o.value = l; $('lang').append(o); } $('lang').value = lang;
  $('lang').onchange = () => { lang = $('lang').value; mem('don_lang', lang); draw(); };
  const wa = Number(qs.get('a')), want = Number.isInteger(wa) && wa >= 10 && wa <= 10000 ? wa : 0; if (want) amt = want; $('num').value = amt; $('name').value = mem('don_name') || '';
  // страницу обновили или вернулись с PayPal, пока шла оплата, — продолжаем ждать тот же счёт
  try { const c = JSON.parse(sessionStorage.getItem('don_pay') || 'null'); if (c && c.id && (c.to || (c.code && /^https:\/\//.test(c.url)) || /^https:\/\/(t\.me|www\.paypal\.com|send\.monobank\.ua)\//.test(c.url))) { cur = c; if (qs.get('back') === '0') { setCur(null); errKey = 'back0'; } else { state = 'pay'; qr(c); check(); } } } catch (e) {}
  if (qs.has('back')) history.replaceState(null, '', location.pathname + location.hash);
  draw(); load(); setInterval(() => { if (!document.hidden) load(); }, 20000);
})();
