# Бере інтерфейс ПК-версії, додає «перехоплювач» (тест швидкості й перевірка інтернету — у браузері),
# ховає те, що є лише на ПК, стискає gzip і пише src/page.h
import gzip, re
import os
HERE = os.path.dirname(os.path.abspath(__file__))
html = open(os.path.join(HERE, 'ui_pc.html'), encoding='utf-8').read()
shim = r"""<style>.srow:has(#autoSw),.srow:has(#traySw){display:none!important}
#weakBar{display:none;margin:0 0 14px}#weakBar.on{display:flex;flex-wrap:wrap}#weakBar input,#pairIn{background:var(--raise);border:1px solid var(--line2);color:var(--text);border-radius:10px;padding:8px 10px;font:inherit;width:170px}
.stbars{display:flex;align-items:flex-end;gap:3px;height:140px;padding:10px 20px 4px}.stbars div{flex:1;min-width:3px;background:var(--down);border-radius:3px 3px 0 0;opacity:.85;position:relative}.stbars div i{position:absolute;left:0;right:0;bottom:0;background:var(--up,#9b7bff);border-radius:3px 3px 0 0}
.stlbl{display:flex;justify-content:space-between;padding:0 20px 12px;color:var(--muted);font-size:12px}.sttbl{overflow:auto;max-height:520px;padding:0 6px 10px}.sttbl td{padding:9px 14px;border-bottom:1px solid var(--line);white-space:nowrap;font-variant-numeric:tabular-nums}.sttbl td.n{max-width:260px;overflow:hidden;text-overflow:ellipsis}
.stk{padding:14px 20px 18px}.stk b{display:block;font-size:28px;font-weight:300}.stk span{color:var(--muted);font-size:13px}.stnote{color:var(--muted);font-size:12px;padding:0 20px 16px}</style>
<script>
(() => {
  // ---- тест швидкості прямо в браузері (через speed.cloudflare.com), щоб міряти ваш пристрій, а не плату ----
  const SP = { phase: 'idle', ping: 0, jitter: 0, down: 0, up: 0, live: 0, progress: 0, err: '' }; let stop = false, running = false;
  const H = 'https://speed.cloudflare.com';
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  async function phase(upload, threads, dur, p0, p1) {
    let bytes = 0, done = false; const t0 = performance.now(); const win = []; let warmT = 0, warmB = 0; const ctrls = [];
    const down = async () => { while (!done && !stop) { const ac = new AbortController(); ctrls.push(ac); try { const r = await fetch(H + '/__down?bytes=25000000&r=' + Math.random(), { signal: ac.signal, cache: 'no-store' }); const rd = r.body.getReader(); for (;;) { const { done: d, value } = await rd.read(); if (d || done || stop) { if (!d) ac.abort(); break; } bytes += value.length; } } catch (e) { await sleep(200); } } };
    const blob = new Blob([new Uint8Array(8 << 20)]);
    const up = () => new Promise(res => { const run = () => { if (done || stop) return res(); const x = new XMLHttpRequest(); let last = 0; x.open('POST', H + '/__up'); x.upload.onprogress = e => { bytes += e.loaded - last; last = e.loaded; }; x.onloadend = () => run(); ctrls.push({ abort: () => x.abort() }); x.send(blob); }; run(); });
    const ws = []; for (let k = 0; k < threads; k++) ws.push(upload ? up() : down());
    while (!stop) { await sleep(100); const t = performance.now() - t0; win.push([t, bytes]); while (win.length > 1 && t - win[0][0] > 1000) win.shift();
      SP.live = win.length > 1 ? (bytes - win[0][1]) * 8 / 1e6 / ((t - win[0][0]) / 1000) : 0; if (!warmT && t >= 1500) { warmT = t; warmB = bytes; }
      SP.progress = p0 + (p1 - p0) * Math.min(1, t / dur); if (t >= dur) break; }
    done = true; const tEnd = performance.now() - t0, bEnd = bytes; ctrls.forEach(c => { try { c.abort(); } catch (e) {} });
    return !warmT || tEnd <= warmT ? 0 : (bEnd - warmB) * 8 / 1e6 / ((tEnd - warmT) / 1000);
  }
  async function run() {
    running = true; stop = false; Object.assign(SP, { phase: 'ping', ping: 0, jitter: 0, down: 0, up: 0, live: 0, progress: 0, err: '' });
    const pings = [];
    for (let k = 0; k < 13 && !stop; k++) { const t = performance.now(); try { await fetch(H + '/__down?bytes=0&r=' + Math.random(), { cache: 'no-store' }); if (k) pings.push(performance.now() - t); } catch (e) {} SP.progress = .08 * k / 13; if (pings.length) SP.live = pings[pings.length - 1]; }
    if (!pings.length) { Object.assign(SP, { phase: stop ? 'idle' : 'error', err: 'немає з\'єднання з сервером тесту' }); running = false; return; }
    pings.sort((a, b) => a - b); SP.ping = pings[pings.length >> 1]; let j = 0; for (let k = 1; k < pings.length; k++) j += Math.abs(pings[k] - pings[k - 1]); SP.jitter = j / Math.max(1, pings.length - 1);
    SP.phase = 'down'; SP.live = 0; SP.down = await phase(false, 6, 10000, .08, .54);
    if (!stop) { SP.phase = 'up'; SP.live = 0; SP.up = await phase(true, 4, 9000, .54, 1); }
    SP.phase = stop ? 'idle' : 'done'; SP.live = 0; SP.progress = stop ? 0 : 1;
    if (!stop) try { await fetch('/api/speedResult', { method: 'POST', body: [SP.down, SP.up, SP.ping].map(x => x.toFixed(1)).join('&') }); } catch (e) {}
    running = false;
  }
  // ---- перевірка інтернету з вашого пристрою ----
  async function netcheck() {
    const o = { internet: false, internetMs: 0, dns: false, dnsMs: 0, ipv6: false, ipv6Addr: '', ip: '', org: '', where: '', viaStarlink: null };
    let t = performance.now(); try { await fetch(H + '/__down?bytes=0&r=' + Math.random(), { cache: 'no-store' }); o.internet = true; o.dns = true; o.internetMs = Math.round(performance.now() - t); o.dnsMs = o.internetMs; } catch (e) {}
    try { const r = await fetch('https://api6.ipify.org?format=json', { cache: 'no-store' }); const j = await r.json(); o.ipv6 = !!j.ip; o.ipv6Addr = j.ip || ''; } catch (e) {}
    try { const r = await fetch('https://ipinfo.io/json', { cache: 'no-store' }); const j = await r.json(); o.ip = j.ip || ''; o.org = j.org || ''; o.where = (j.city || '') + (j.country ? ', ' + j.country : ''); o.viaStarlink = /14593|SpaceX|Space Exploration/.test(o.org); } catch (e) {}
    return o;
  }
  const json = o => new Response(JSON.stringify(o), { headers: { 'Content-Type': 'application/json' } });
  const F = window.fetch.bind(window);
  window.fetch = (u, opt) => {
    const p = typeof u === 'string' ? u : (u && u.url) || '';
    if (p.endsWith('/api/speedStart')) { if (!running) run(); return Promise.resolve(json(SP)); }
    if (p.endsWith('/api/speedStop')) { stop = true; return Promise.resolve(json(SP)); }
    if (p.endsWith('/api/speedStatus')) return Promise.resolve(json(SP));
    if (p.endsWith('/api/netcheck')) return netcheck().then(json);
    return F(u, opt);
  };
})();
</script>"""
extra = r"""<script>
(() => {
  const F = window.fetch;
  let last = null;
  const showDenied = t => setTimeout(() => { try { modal('Потрібне підтвердження', t, [['Зрозуміло', '', null]]); } catch (e) { alert(t); } }, 60);
  window.fetch = (u, opt) => {
    const p = typeof u === 'string' ? u : (u && u.url) || '';
    const r = F(u, opt);
    if (!p.includes('/api/') || p.endsWith('/api/stats')) return r;
    return r.then(res => { if (!res.ok || !(res.headers.get('content-type') || '').includes('json')) return res;
      return res.clone().json().then(j => { if (j && typeof j === 'object') { if ('weakPass' in j) { last = j; weak(j.weakPass); } if (Array.isArray(j.leds)) j.leds.forEach((t, k) => { const el = $$('led' + k); if (el && t) el.textContent = t; }); if ('ledsOff' in j && $$('ledsOffSw')) $$('ledsOffSw').classList.toggle('on', !!j.ledsOff); if (j.board && $$('boardName')) $$('boardName').textContent = j.board; if (Array.isArray(j.pins)) j.pins.forEach((n, k) => { const el = $$('pin' + k); if (el) el.textContent = n; }); if (j.denied) showDenied(j.denied); } return res; }).catch(() => res); });
  };
  const $$ = id => document.getElementById(id);
  const E = s => String(s == null ? '' : s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
  const post = (fn, ...a) => F('/api/' + fn, { method: 'POST', body: a.map(x => encodeURIComponent(String(x))).join('&') }).then(r => r.json());
  function weak(on) { const b = $$('weakBar'); if (b) b.classList.toggle('on', !!on); }
  function setup() {
    const m = $$('main'); if (!m) return;
    const bar = document.createElement('div'); bar.className = 'warnbar'; bar.id = 'weakBar';
    bar.innerHTML = '<p style="flex:1 1 280px"><b>Змініть пароль панелі.</b> Зараз стоїть стандартний — будь-хто в мережі Starlink міг би зайти сюди й керувати тарілкою. Поки пароль не змінено, кнопки керування тарілкою й оновлення плати вимкнені. Логін лишається <b>admin</b>. Спершу <b>коротко натисніть кнопку BOOT на платі</b> — після цього 5 хвилин можна зберегти новий пароль (так плата знає, що це ви).</p><input type="password" id="np1" placeholder="Новий пароль, від 8 символів" autocomplete="new-password"><input type="password" id="np2" placeholder="Ще раз" autocomplete="new-password"><button class="pill" id="npGo">Зберегти</button>';
    m.prepend(bar); if (last) weak(last.weakPass);
    $$('npGo').onclick = () => { const a = $$('np1').value, b = $$('np2').value; if (a !== b) return toast('Паролі не однакові'); post('setPass', a, b).then(r => { if (r.ok) { weak(false); modal('Пароль змінено', 'Браузер зараз попросить увійти знову: логін admin і ваш новий пароль. Запишіть пароль — без нього в панель не зайти (інакше лишиться тільки повне скидання кнопкою BOOT, яке стирає все).', [['Добре', '', () => location.reload()]]); } else toast(r.err || 'Не вийшло'); }).catch(() => location.reload()); };
    const ps = $$('pairSet'), pn = $$('pairNew');
    if (ps) ps.onclick = () => { const v = $$('pairIn').value.trim(); if (!/^\d{6}$/.test(v)) return toast('Код — 6 цифр'); post('setPairCode', v).then(r => toast(r.ok ? 'Код змінено. Введіть його й на телефоні.' : (r.err || 'Не вийшло'))); };
    if (pn) pn.onclick = () => post('setPairCode', 'new').then(r => toast(r.ok ? 'Новий код готовий. Введіть його й на телефоні.' : (r.err || 'Не вийшло')));
    const sb = document.querySelector('#menu button[data-p="stats"]'); if (sb) sb.addEventListener('click', loadStats);
    const cs = $$('stCsv'); if (cs) cs.onclick = csv;
    const lo = $$('ledsOffSw'); if (lo) lo.onkeydown = e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); lo.click(); } }; if (lo) lo.onclick = () => { const v = !lo.classList.contains('on'); post('setOption', 'ledsOff', v).then(o => { if (o.denied) { showDenied(o.denied); return; } lo.classList.toggle('on', !!o.ledsOff); toast(o.ledsOff ? 'Лампочки вимкнено' : 'Лампочки знову працюють'); }); };
  }
  let ST = null;
  const gbs = b => b > 0 ? (b / 1e9 < 10 ? (b / 1e9).toFixed(2) : (b / 1e9).toFixed(1)) : '0';
  const hm = s => { s = s || 0; const h = Math.floor(s / 3600), m = Math.floor(s % 3600 / 60); return h ? h + ' год ' + m + ' хв' : m + ' хв'; };
  const dstr = d => String(d).replace(/^(\d{4})(\d\d)(\d\d)$/, '$3.$2');
  const tstr = s => { if (!s || s < 1e9) return '—'; const d = new Date(s * 1000); return d.toLocaleDateString('uk-UA', { day: '2-digit', month: '2-digit' }) + ' ' + d.toLocaleTimeString('uk-UA', { hour: '2-digit', minute: '2-digit' }); };
  function bars(el, arr, val, l0, l1, t0, t1) {
    const max = Math.max(1, ...arr.map(val)); el.innerHTML = arr.map(r => { const v = val(r), up = r.up || 0; return '<div title="' + E(r.t) + '" style="height:' + Math.max(2, v / max * 100) + '%"><i style="height:' + (v ? up / v * 100 : 0) + '%"></i></div>'; }).join('');
    $$(l0).textContent = t0; $$(l1).textContent = t1;
  }
  function loadStats() {
    $$('stSub').textContent = 'завантажую…';
    F('/api/stats', { method: 'POST', body: '' }).then(r => r.json()).then(s => {
      ST = s; const days = s.days.slice(-30), hours = s.hours.slice(-48);
      days.forEach(r => r.t = dstr(r.d) + ': ↓ ' + gbs(r.down) + ' ГБ, ↑ ' + gbs(r.up) + ' ГБ'); hours.forEach(r => r.t = String(r.h).slice(-2) + ':00 — ' + gbs(r.down + r.up) + ' ГБ');
      bars($$('stDays'), days, r => r.down + r.up, 'stD0', 'stD1', days.length ? dstr(days[0].d) : '', days.length ? dstr(days[days.length - 1].d) : 'ще немає даних');
      bars($$('stHours'), hours, r => r.down + r.up, 'stH0', 'stH1', hours.length ? String(hours[0].h).slice(-2) + ':00' : '', hours.length ? String(hours[hours.length - 1].h).slice(-2) + ':00' : '');
      $$('stDayT').innerHTML = s.days.slice().reverse().map(r => '<tr><td>' + dstr(r.d) + '</td><td>' + gbs(r.down) + '</td><td>' + gbs(r.up) + '</td><td>' + r.maxDev + '</td><td>' + r.uniq + '</td><td>' + hm(r.off) + '</td><td>' + hm(r.obs) + '</td><td>' + (r.ping ? r.ping.toFixed(0) + ' мс' : '—') + '</td></tr>').join('') || '<tr><td colspan="8">Дані з\'являться, коли плата попрацює хоча б годину.</td></tr>';
      const dv = s.devices.slice().sort((a, b) => (b.online - a.online) || (b.last - a.last));
      $$('stDevT').innerHTML = dv.map(d => '<tr><td class="n" title="' + E(d.name) + '">' + (d.trusted ? '' : '⚠ ') + E(d.name) + '</td><td>' + E(d.ip) + '</td><td>' + E(d.mac) + '</td><td>' + (d.online ? '● у мережі' : '—') + '</td><td>' + tstr(d.first) + '</td><td>' + tstr(d.last) + '</td><td>' + hm(d.onToday) + '</td><td>' + hm(d.onTotal) + '</td><td>' + gbs(d.today) + ' ГБ</td><td>' + gbs(d.month) + ' ГБ</td></tr>').join('');
      const on = dv.filter(d => d.online).length, mon = dv.reduce((a, d) => a + (d.month || 0), 0);
      $$('stKnown').textContent = dv.length; $$('stOn').textContent = on; $$('stMon').textContent = gbs(mon) + ' ГБ';
      $$('stDevSub').textContent = '⚠ — не позначені як «моє». Трафік видно лише для пристроїв, підключених через Wi-Fi роутера Starlink.';
      $$('stSub').textContent = 'що плата зібрала про мережу · ' + (s.ver || '');
      $$('stFoot').textContent = s.router + ' · ' + s.scan + ' · Пам\'ять плати: ' + Math.round(s.fsUsed / 1024) + ' з ' + Math.round(s.fsTotal / 1024) + ' КБ, оперативної вільно ' + Math.round(s.heap / 1024) + ' КБ (найменше було ' + Math.round(s.heapMin / 1024) + '). Плата зберігає 62 дні по днях і 48 годин по годинах, до 160 пристроїв.';
    }).catch(() => { $$('stSub').textContent = 'не вдалося завантажити'; });
  }
  function csv() {
    if (!ST) return toast('Спершу відкрийте сторінку, щоб дані завантажились');
    const q = v => '"' + String(v == null ? '' : v).replace(/"/g, '""') + '"';
    const rows = [['Ім\'я', 'IP', 'MAC', 'Вперше', 'Востаннє', 'Онлайн сьогодні, хв', 'Онлайн усього, год', 'Сьогодні ГБ', 'За місяць ГБ', 'Моє']].concat(ST.devices.map(d => [d.name, d.ip, d.mac, tstr(d.first), tstr(d.last), Math.round(d.onToday / 60), (d.onTotal / 3600).toFixed(1), gbs(d.today), gbs(d.month), d.trusted ? 'так' : 'ні']));
    rows.push([]); rows.push(['День', '↓ ГБ', '↑ ГБ', 'Найбільше пристроїв', 'Різних', 'Без інтернету, хв', 'Перешкоди, хв', 'Затримка, мс']);
    ST.days.forEach(r => rows.push([dstr(r.d), gbs(r.down), gbs(r.up), r.maxDev, r.uniq, Math.round(r.off / 60), Math.round(r.obs / 60), r.ping ? r.ping.toFixed(0) : '']));
    const blob = new Blob(['\ufeff' + rows.map(r => r.map(q).join(';')).join('\r\n')], { type: 'text/csv;charset=utf-8' });
    const a = document.createElement('a'); a.href = URL.createObjectURL(blob); a.download = 'starlink-stats.csv'; document.body.appendChild(a); a.click(); a.remove();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', setup); else setup();
})();
</script>"""
LEDCARD = r'''<div class="card c4"><h2>Лампочки й кнопка на платі <span id="boardName"></span></h2><div style="padding:14px 20px 20px"><div class="srow" style="padding:10px 0 0"><div class="t"><b>Вимкнути всі лампочки</b><span>Нічого не світить і не блимає, плата працює як завжди. Лише кнопка BOOT коротко підсвічує свої дії. Червоний вогник живлення на платі програмою не вимикається.</span></div><div class="switch" id="ledsOffSw" role="switch" tabindex="0"></div></div><p class="note"><b>1 — інтернет</b> (вивід <span id="pin0">—</span>): <span id="led0">—</span></p><p class="note" style="margin-top:8px"><b>2 — GPS</b> (вивід <span id="pin1">—</span>): <span id="led1">—</span></p><p class="note" style="margin-top:8px"><b>3 — плата</b> (вивід <span id="pin2">—</span> і синій світлодіод): <span id="led2">—</span></p><p class="note" style="margin-top:12px">Горить — усе працює, не горить — причину написано вище. Блимають лампочки лише тоді, коли ви тримаєте BOOT. Кожну лампочку: довга ніжка через резистор 220–330 Ом до свого виводу, коротка — до GND. Якщо плата зависне, вона сама перезапуститься.</p><p class="note" style="margin-top:12px"><b>Повне скидання</b> (також якщо забули пароль). Затисніть кнопку BOOT на ввімкненій платі на 10 секунд, поки не загоряться всі три лампочки, і відпустіть. Плата зітре все: Wi-Fi, пароль, код синхронізації, налаштування, імена пристроїв, статистику й події — і запуститься, як щойно прошита. Потім підключіться до мережі «Starlink-Monitor» і налаштуйте Wi-Fi знову; пароль панелі стане <b>starlink</b>. Щоб змінити Wi-Fi: увімкніть плату і, поки синій світлодіод часто блимає (перші 3 секунди), затисніть BOOT на 5 секунд — з'явиться мережа «Starlink-Monitor» для налаштування.</p></div></div>
        '''
PAIR = r'''<div class="card c4"><h2>Синхронізація з телефоном</h2><div style="padding:14px 20px 20px"><p class="note" style="margin-bottom:12px">Плата обмінюється з телефоном (і з програмою на ПК, якщо вона є) іменами пристроїв, позначками «моє», трафіком і подіями. На телефоні: Налаштування → «Синхронізація з ПК», введіть цей код:</p><div class="code" id="pairCode">——————</div><p class="note" style="margin-top:12px">Якщо у вас працює й програма на ПК, введіть сюди її код — тоді всі троє будуть з одним кодом.</p><div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:8px"><input id="pairIn" inputmode="numeric" maxlength="6" placeholder="6 цифр"><button class="pill ghost" id="pairSet">Змінити код</button><button class="pill ghost" id="pairNew">Новий код</button></div><p class="note" id="syncInfo" style="margin-top:12px"></p></div></div>'''
STATSBTN = r'''<button data-p="stats"><svg viewBox="0 0 24 24"><path d="M4 20V10M10 20V4M16 20v-7M22 20H2"/></svg>Статистика</button>
      '''
STATSSEC = r'''<!-- ================= СТАТИСТИКА (плата) ================= -->
    <section class="page" id="p-stats">
      <div class="ph"><h1>Статистика</h1><span class="sub" id="stSub">що плата зібрала про мережу</span><span class="grow"></span><button class="pill ghost" id="stCsv">Завантажити таблицю (CSV)</button></div>
      <div class="grid">
        <div class="card c4"><div class="stk"><b id="stKnown">—</b><span>пристроїв плата бачила</span></div></div>
        <div class="card c4"><div class="stk"><b id="stOn">—</b><span>зараз у мережі</span></div></div>
        <div class="card c4"><div class="stk"><b id="stMon">—</b><span>трафік за місяць (↓+↑)</span></div></div>
        <div class="card c12"><h2>Трафік по днях <span>↓ завантаження · ↑ віддача, останні 30 днів</span></h2><div class="stbars" id="stDays"></div><div class="stlbl"><span id="stD0"></span><span id="stD1"></span></div></div>
        <div class="card c12"><h2>Останні 48 годин <span>трафік по годинах</span></h2><div class="stbars" id="stHours" style="height:90px"></div><div class="stlbl"><span id="stH0"></span><span id="stH1"></span></div></div>
        <div class="card c12"><h2>По днях</h2><div class="sttbl"><table><thead><tr><th>День</th><th>↓ ГБ</th><th>↑ ГБ</th><th>Найбільше пристроїв</th><th>Різних пристроїв</th><th>Без інтернету</th><th>Перешкоди</th><th>Затримка</th></tr></thead><tbody id="stDayT"></tbody></table></div></div>
        <div class="card c12"><h2>Усі пристрої <span id="stDevSub"></span></h2><div class="sttbl"><table><thead><tr><th>Ім'я</th><th>IP</th><th>MAC</th><th>Зараз</th><th>Вперше</th><th>Востаннє</th><th>Сьогодні онлайн</th><th>Усього онлайн</th><th>Сьогодні</th><th>За місяць</th></tr></thead><tbody id="stDevT"></tbody></table></div><p class="stnote" id="stFoot"></p></div>
      </div>
    </section>

    '''

def sub(old, new, html):
    assert old in html, 'не знайдено: ' + old[:60]
    return html.replace(old, new, 1)
i = html.index('<div class="card c4"><h2>Синхронізація з телефоном</h2>'); j = html.index('<div class="card c8"><h2>Програма</h2>')
html = html[:i] + PAIR + '\n        ' + LEDCARD + html[j:]
html = sub('<button data-p="speed">', STATSBTN + '<button data-p="speed">', html)
html = sub('<!-- ================= ПОДІЇ ================= -->', STATSSEC + '<!-- ================= ПОДІЇ ================= -->', html)
html = sub('Працює, поки програма запущена.', 'Працює, поки плата ввімкнена.', html)
html = sub('<div class="card c8"><h2>Програма</h2><div class="set">', '<div class="card c8"><h2>Програма</h2><div class="set"><div class="srow"><div class="t"><b>Прошивка плати</b><span>Завантажити на плату новий файл .bin по Wi-Fi. Налаштування збережуться.</span></div><a class="pill ghost" href="/update" style="text-decoration:none">Оновити плату</a></div>', html)
# «Небо» веде на сторінку самої тарілки: там її справжня карта перешкод. Вкладка окрема (щоразу та сама), щоб монітор і його графік лишалися відкритими
html = sub('function go(p) {', '''function go(p) {
  if (p === 'sky') { const u = 'http://192.168.100.1/', w = window.open(u, 'starlinkDish'); if (w) w.focus(); else location.href = u; return; }''', html)
# по http браузер не дає navigator.clipboard — копіюємо запасним способом
html = sub('navigator.clipboard.writeText(pretty)', 'copyText(pretty)', html)
html = sub('function exportReport(copy) {', '''function copyText(t) {
  if (navigator.clipboard) return navigator.clipboard.writeText(t);
  return new Promise((res, rej) => { const a = document.createElement('textarea'); a.value = t; a.style.cssText = 'position:fixed;left:-9999px;top:0'; document.body.appendChild(a); a.select(); const ok = document.execCommand('copy'); a.remove(); ok ? res() : rej(); });
}
function exportReport(copy) {''', html)
html = sub(".then(r => toast(r.ok ? 'Адреси збережено'", ".then(r => r.denied || toast(r.ok ? 'Адреси збережено'", html)
# На телефоні бічне меню займало понад половину екрана, і кнопки сторінок були за його краєм: там лишаємо самі значки
html = sub('@media (prefers-reduced-motion:reduce){*{transition:none!important}}', """@media (prefers-reduced-motion:reduce){*{transition:none!important}}
@media (max-width:720px){
.shell{grid-template-columns:52px minmax(0,1fr)} aside{padding:14px 6px 12px} main{padding:16px 12px 30px}
.logo{padding:0 0 14px;justify-content:center} .logo div,.unit,.side-foot{display:none}
.menu button{font-size:0;gap:0;justify-content:center;padding:11px 0} .menu button.on::before{left:-6px}
.menu .cnt{position:absolute;right:1px;top:1px;min-width:16px;height:16px;font-size:10px;padding:0 4px}
.ph,.warnbar,.srow{flex-wrap:wrap} .srow{gap:10px 12px;padding:14px 16px} .srow .t{flex:1 1 170px}
.big b{font-size:24px} .big b small{font-size:11px;margin-left:2px} .dl{grid-template-columns:minmax(0,1fr) minmax(0,1fr);column-gap:12px;padding:14px 16px 18px}
main .spd-tiles{gap:6px} main .spd-tile{padding:10px 8px;min-width:0} main .spd-tile b{font-size:20px} main .spd-tile label{font-size:11px} main .spd-tile label i{display:none}
}""", html)
# Кнопка «Очистити події»
html = sub('<span class="sub">усе, що відбувалося з тарілкою та мережею</span></div>', '<span class="sub">усе, що відбувалося з тарілкою та мережею</span><span class="grow"></span><button class="pill ghost" id="evClear">Очистити події</button></div>', html)
html = sub("document.querySelectorAll('#evChips button')", '''$('evClear').onclick = () => modal('Очистити всі події?', 'Плата зітре весь журнал подій, повернути його не можна. Пристрої, їхні імена й статистика залишаться.', [
  ['Очистити', 'danger', () => api('clearEvents').then(r => { if (!r.ok) throw 0; evGen++; S.events = []; renderEvents(); renderLastEvents(); toast('Події очищено'); }).catch(() => toast('Не вдалося очистити. Спробуйте ще раз.'))], ['Скасувати', 'ghost']]);
document.querySelectorAll('#evChips button')''', html)
html = sub('Подій поки немає. Програма записує їх, поки працює (навіть згорнута в трей).', 'Подій поки немає. Плата записує їх, поки ввімкнена.', html)
# Плата слабша за комп'ютер: поки вона не відповіла, вдруге те саме не питаємо, а «не відповідає» показуємо, лише коли мовчить понад 6 секунд
i = html.index('function poll() {'); j = html.index('// ================= відмальовування', i)
html = html[:i] + '''const busy = {}; let okAt = performance.now(), evGen = 0;
function once(name, ms, run) {
  if (busy[name]) return; busy[name] = 1; const c = new AbortController(), k = setTimeout(() => c.abort(), ms);
  run({ signal: c.signal }).finally(() => { clearTimeout(k); busy[name] = 0; });
}
function poll() {
  once('state', 10000, o => fetch('/api/state', o).then(r => r.json()).then(s => { okAt = performance.now(); update(s); })
    .catch(() => { if (performance.now() - okAt > 6000) update({ dishOk: false, state: 'Плата не відповідає', devices: (S.s && S.s.devices) || [] }); }));
}
function loadEvents() {
  const g = evGen; once('events', 20000, o => fetch('/api/events', o).then(r => r.json()).then(e => { if (g !== evGen) return; S.events = e; renderEvents(); renderLastEvents(); }).catch(() => {}));
}
function requestSky() { once('sky', 45000, () => api('requestSky').then(m => { if (m && m.rows) { S.map = m; HSKY.setMap(m); drawSky(); } }).catch(() => {})); }

''' + html[j:]
html = html.replace('<head>', '<head>' + shim, 1) if '<head>' in html else shim + html
html = html.replace('</body>', extra + '\n</body>', 1)
data = gzip.compress(html.encode('utf-8'), 9)
with open(os.path.join(HERE, '..', 'src', 'page.h'), 'w') as f:
    f.write('#pragma once\n#include <pgmspace.h>\nconst uint32_t PAGE_GZ_LEN = %d;\nconst uint8_t PAGE_GZ[] PROGMEM = {' % len(data))
    f.write(','.join(str(b) for b in data)); f.write('};\n')
print('page', len(html), '->', len(data))
