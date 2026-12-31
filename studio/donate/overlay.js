/* Окно для OBS. #k=ключ — оповещения; &w=goal — полоса цели; &w=last / &w=top — списки.
   Опрос раз в 2 с: переживает обрыв связи и перезапуск OBS (номер последнего показанного — в памяти браузера). */
(function () {
  'use strict';
  const $ = (id) => document.getElementById(id), K = Don.key(), W = new URLSearchParams(location.hash.slice(1)).get('w') || 'alert', SEEN = 'don_seq';
  let seq = +(function () { try { return localStorage.getItem(SEEN); } catch (e) { return 0; } })() || 0, first = !seq, queue = [], busy = null, conf = {}, fails = 0;
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const fx = W === 'alert' ? new DonFX.Star($('cv')) : null;
  $(W === 'alert' ? 'alert' : W === 'goal' ? 'goal' : 'lst').hidden = false;
  const bad = (t) => { $('bad').hidden = !t; $('bad').textContent = t || ''; };

  async function show(d) {
    const T = d.t || 0, secs = conf.dur + Math.min(8, d.msg.length / 28), me = busy = { seq: d.seq, off: false };
    $('who').textContent = d.name || 'Без имени'; Don.put($('sum'), Don.sum(d));
    const box = $('msg'); box.textContent = ''; box.hidden = !d.msg;
    // буквы стоят на местах сразу и только проявляются: строки не прыгают
    const L = Array.from(d.msg).map((c) => { const i = Don.el('i', c); return i; }); L.forEach((i) => box.appendChild(i));
    $('alert').classList.add('on');
    DonFX.sound(T, conf.vol); const anim = fx.play(T, secs);
    await wait(650); if (!me.off) $('txt').classList.add('on');
    await wait(450); const step = Math.min(45, 3500 / (L.length || 1));
    for (const i of L) { if (me.off) break; i.classList.add('on'); await wait(step); }
    await anim; $('txt').classList.remove('on'); $('alert').classList.remove('on');
    await wait(450); busy = null; next();
  }
  function next() {
    if (busy || !queue.length) return;
    const d = queue.shift(); seq = Math.max(seq, d.seq); try { localStorage.setItem(SEEN, seq); } catch (e) {}
    show(d);
  }
  function list(a) {
    const ul = $('ul'); ul.textContent = '';
    a.slice(0, 5).forEach((d) => { const li = Don.el('li'); li.append(Don.el('b', d.name || 'Без имени'), Don.put(Don.el('span'), Don.sum(d))); ul.append(li); });
    $('lst').firstElementChild.hidden = !a.length;
  }
  async function poll() {
    const top = queue.length ? queue[queue.length - 1].seq : busy ? Math.max(seq, busy.seq) : seq;
    const j = await Don.api('feed?after=' + (W === 'alert' ? top : 0) + (W === 'alert' ? '' : '&view=' + W), { key: K, wait: 10000 });
    if (!j.ok) {
      fails++;
      if (j.err === 'key') { bad('Ссылка устарела: возьми новую в панели или у бота (/donat)'); setTimeout(poll, 30000); return; }
      setTimeout(poll, Math.min(15000, 2000 * fails)); return;   // нет связи: молча ждём, в кадр ничего не выводим
    }
    fails = 0; bad(''); conf = j;
    if (W === 'goal') { const g = j.goal; $('goal').hidden = !g; if (g) { $('gt').textContent = g.title || 'Цель'; Don.put($('gn'), Don.sum({ amt: g.have, cur: g.cur }) + ' / ' + Don.sum({ amt: g.need, cur: g.cur })); $('gb').style.width = Math.min(100, g.have / g.need * 100) + '%'; } }
    else if (W !== 'alert') list(W === 'top' ? j.top : j.last);
    else {
      // база на сервере начата заново — номера меньше нашего: начинаем с её конца
      if (seq > j.max) { seq = j.max; try { localStorage.setItem(SEEN, seq); } catch (e) {} }
      // самый первый запуск: старое не показываем
      else if (first) { seq = j.max; try { localStorage.setItem(SEEN, seq); } catch (e) {} }
      else { queue = queue.filter((d) => d.seq > j.skip); for (const d of j.items) if (d.seq > top) queue.push(d); if (busy && busy.seq <= j.skip && !busy.off) { busy.off = true; fx.clear(); } next(); }
      first = false;
    }
    setTimeout(poll, W === 'alert' ? 2000 : 5000);
  }
  if (!K) return bad('В ссылке нет ключа: возьми её в панели или у бота (/donat)');
  poll();
})();
