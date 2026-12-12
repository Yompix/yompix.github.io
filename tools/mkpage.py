# Бере інтерфейс ПК-версії, додає «перехоплювач» (тест швидкості й перевірка інтернету — у браузері),
# ховає те, що є лише на ПК, стискає gzip і пише src/page.h
import gzip, re
html = open('/home/claude/design/ui_pc.html', encoding='utf-8').read()
shim = r"""<style>.card.c4:has(#pairCode),.srow:has(#autoSw),.srow:has(#traySw){display:none!important}</style>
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
html = html.replace('<head>', '<head>' + shim, 1) if '<head>' in html else shim + html
html = html.replace('Запускати разом з Windows', 'Запускати разом з Windows')
data = gzip.compress(html.encode('utf-8'), 9)
with open('/home/claude/esp/monitor/src/page.h', 'w') as f:
    f.write('#pragma once\n#include <pgmspace.h>\nconst uint32_t PAGE_GZ_LEN = %d;\nconst uint8_t PAGE_GZ[] PROGMEM = {' % len(data))
    f.write(','.join(str(b) for b in data)); f.write('};\n')
print('page', len(html), '->', len(data))
