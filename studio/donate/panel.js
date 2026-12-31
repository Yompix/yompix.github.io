/* Панель донатов владельца. Ключ — в части адреса после #, на сервер уходит только заголовком. */
(function () {
  'use strict';
  const $ = (id) => document.getElementById(id), K = Don.key(), HERE = location.href.replace(/[^/]*([?#].*)?$/, '');
  let S = null, tm = 0, dirty = {};
  const say = (t) => { $('msgbar').textContent = t; $('msgbar').hidden = false; clearTimeout(tm); tm = setTimeout(() => { $('msgbar').hidden = true; }, 3500); };
  const ERR = { net: 'Нет связи с сервером. Проверь интернет и нажми ещё раз.', gone: 'Этого доната уже нет в списке.', slow: 'Слишком часто. Подожди минуту.', amount: 'Впиши сумму.', link: 'Нужна ссылка, которая начинается с https://' };
  const stop = (t) => { $('all').hidden = true; $('stop').hidden = false; $('stop').textContent = t; };
  async function act(b, ok) { const j = await Don.api('panel', { key: K, body: b }); if (!j.ok) { if (j.err === 'key') stop('Ссылка устарела. Напиши боту /donat, он пришлёт новую.'); else say(ERR[j.err] || 'Не получилось. Попробуй ещё раз.'); return false; } S = j; draw(); if (ok) say(ok); return true; }
  const copy = async (t) => { if (await Don.copy(t)) say('Скопировано'); else prompt('Скопируй ссылку:', t); };
  const btn = (t, f, w) => { const b = Don.el('button', t, 'btn' + (w ? ' w' : '')); b.type = 'button'; b.onclick = f; return b; };
  const when = (ts) => new Date(ts).toLocaleString('ru-RU', { day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });

  function links() {
    const L = [['Для зрителей', HERE, 1], ['Оповещения (OBS)', HERE + 'overlay.html#k=' + S.obs], ['Полоса цели (OBS)', HERE + 'overlay.html#k=' + S.obs + '&w=goal'], ['Последние донаты (OBS)', HERE + 'overlay.html#k=' + S.obs + '&w=last'], ['Топ за 30 дней (OBS)', HERE + 'overlay.html#k=' + S.obs + '&w=top']];
    $('links').textContent = '';
    L.forEach(([n, u, pub]) => { const d = Don.el('div', null, 'lk'), r = Don.el('div', null, 'row'); d.append(Don.el('p', n)); r.append(btn('Скопировать', () => copy(u), pub), btn('Открыть', () => window.open(u, '_blank', 'noopener'))); d.append(r); $('links').append(d); });
  }
  function draw() {
    $('stop').hidden = true; $('all').hidden = false;
    const c = S.cfg, on = S.seen;
    $('live').textContent = on ? 'OBS на связи' : 'Окно OBS не открыто'; $('live').classList.toggle('on', !!on);
    [['s1', 'day'], ['s2', 'month'], ['s3', 'all']].forEach(([i, k]) => { const v = S.sum[k]; Don.put($(i), Don.sum({ amt: Math.round(v.usd * 100) / 100, cur: 'USD' })); Don.put($(i + 'n'), v.stars ? 'из них ' + Don.sum({ amt: v.stars, cur: 'XTR' }) : ''); });
    if (!$('a_c').options.length) S.curs.forEach((c) => { const o = Don.el('option', c); o.value = c; $('a_c').append(o); });
    $('ways').textContent = 'Сейчас принимаем: ' + S.ways.map((w) => ({ stars: 'звёзды', paypal: 'PayPal', mono: 'Monobank', card: 'карту по ссылке банка', crypto: 'крипту' }[w])).join(', ') + '.';
    $('pause').textContent = c.paused ? 'Включить оповещения' : 'Пауза'; $('pause').classList.toggle('w', c.paused);
    if (!dirty.fg) { $('g_on').checked = c.goal.on; $('g_t').value = c.goal.title; $('g_n').value = c.goal.need; $('g_c').value = c.goal.cur; }
    Don.put($('g_h'), S.goal ? 'Собрано ' + Don.sum({ amt: S.goal.have, cur: S.goal.cur }) + ' из ' + Don.sum({ amt: S.goal.need, cur: S.goal.cur }) : 'Сейчас цель нигде не видна.');
    if (!dirty.fc) { ['min', 'dur', 'vol', 'card'].forEach((k) => { $('c_' + k).value = c[k]; }); ['showMsg', 'filter', 'paypal'].forEach((k) => { $('c_' + k).checked = c[k]; }); $('volv').textContent = c.vol + '%'; }
    const box = $('list'); if (box.contains(document.activeElement) && document.activeElement !== document.body && box.dataset.v === JSON.stringify(S.list)) return;
    if (box.dataset.v === JSON.stringify(S.list)) return; box.dataset.v = JSON.stringify(S.list); box.textContent = '';
    if (!S.list.length) box.append(Don.el('p', 'Донатов пока нет. Нажми «Проверка», чтобы увидеть оповещение.', 'note'));
    S.list.forEach((d) => {
      const e = Don.el('div', null, 'd' + (d.hidden ? ' off' : '')), h = Don.el('div', null, 'h'), r = Don.el('div', null, 'row');
      h.append(Don.el('b', d.name || 'Без имени'), Don.put(Don.el('span'), Don.sum(d))); e.append(h); if (d.msg) e.append(Don.el('p', d.msg));
      e.append(Don.el('small', when(d.ts) + (d.hand ? ' · вписан вручную' : '') + (d.held ? ' · спрятано фильтром: ' + d.held : '') + (d.hidden ? ' · скрыт' : '')));
      if (d.held || d.hidden) r.append(btn('Показать', () => act({ act: 'show', id: d.id }, 'Готово'), 1));
      if (!d.hidden) r.append(btn('Повторить', () => act({ act: 'again', id: d.id }, 'Сейчас выйдет на стриме')), btn('Скрыть', () => act({ act: 'hide', id: d.id }, 'Скрыто')));
      if (d.hand) r.append(btn('Удалить', () => { if (confirm('Удалить этот донат?')) act({ act: 'del', id: d.id }, 'Удалено'); }));
      e.append(r); box.append(e);
    });
  }
  async function load() {
    const j = await Don.api('panel', { key: K });
    if (j.ok) { const f = !S; S = j; if (f) links(); draw(); } else if (j.err === 'key') return stop('Ссылка устарела. Напиши боту /donat, он пришлёт новую.'); else if (!S) stop('Нет связи с сервером. Пробую ещё раз…'); else { $('live').textContent = 'Нет связи с сервером'; $('live').classList.remove('on'); }
    setTimeout(load, document.hidden ? 15000 : 5000);
  }
  document.querySelectorAll('[data-test]').forEach((b) => { b.onclick = () => act({ act: 'test', t: +b.dataset.test }, S.cfg.paused ? 'Оповещения на паузе: включи их, чтобы увидеть' : S.seen ? 'Отправлено на стрим' : 'Отправлено. Открой окно оповещений, чтобы увидеть'); });
  $('skip').onclick = () => act({ act: 'skip' }, 'Убрано'); $('pause').onclick = () => act({ act: 'cfg', v: { paused: !S.cfg.paused } }, S.cfg.paused ? 'Оповещения включены' : 'Оповещения на паузе');
  ['fg', 'fc'].forEach((f) => $(f).addEventListener('input', () => { dirty[f] = 1; $('volv').textContent = $('c_vol').value + '%'; }));
  const goal = (reset) => act({ act: 'goal', v: { on: $('g_on').checked, title: $('g_t').value, need: $('g_n').value, cur: $('g_c').value, reset } }, reset ? 'Сбор начат с нуля' : 'Цель сохранена').then((ok) => { if (ok) { dirty.fg = 0; draw(); } });
  $('fg').onsubmit = (e) => { e.preventDefault(); goal(false); }; $('g_r').onclick = () => { if (confirm('Начать сбор с нуля? Сами донаты останутся в списке.')) goal(true); };
  $('fc').onsubmit = async (e) => { e.preventDefault(); if (await act({ act: 'cfg', v: { min: $('c_min').value, dur: $('c_dur').value, vol: $('c_vol').value, showMsg: $('c_showMsg').checked, filter: $('c_filter').checked, card: $('c_card').value, paypal: $('c_paypal').checked } }, 'Сохранено')) { dirty.fc = 0; draw(); } };
  $('fa').onsubmit = async (e) => { e.preventDefault(); if (await act({ act: 'add', name: $('a_n').value, amt: $('a_l').value, cur: $('a_c').value, msg: $('a_m').value }, 'Сейчас выйдет на стриме')) { e.target.reset(); } };
  if (!K) stop('Открой панель по ссылке из бота: команда /donat.'); else load();
})();
