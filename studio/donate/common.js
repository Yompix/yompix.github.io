/* Общее для страниц донатов: адрес сервера и запросы с понятной ошибкой. */
(function () {
  'use strict';
  const local = /^(localhost|127\.0\.0\.1)$/.test(location.hostname);
  const BASE = (local && new URLSearchParams(location.search).get('api')) || 'https://office-dreams-production.up.railway.app';
  async function api(path, o) {
    o = o || {}; const c = new AbortController(), tm = setTimeout(() => c.abort(), o.wait || 15000), h = {};
    if (o.body) h['content-type'] = 'application/json'; if (o.key) h.authorization = 'Bearer ' + o.key;
    try {
      const r = await fetch(BASE + '/api/don/' + path, { method: o.body ? 'POST' : 'GET', headers: h, body: o.body ? JSON.stringify(o.body) : undefined, signal: c.signal, cache: 'no-store' });
      return await r.json();
    } catch (e) { return { ok: false, err: 'net' }; } finally { clearTimeout(tm); }
  }
  const el = (tag, text, cls) => { const e = document.createElement(tag); if (text != null) e.textContent = text; if (cls) e.className = cls; return e; };
  /* сумма с валютой: звёзды, крипта и обычные деньги по правилам языка */
  function sum(d, lang) {
    const L = lang || 'ru', n = Number(d.amt) || 0;
    if (d.cur === 'XTR') return n.toLocaleString(L) + '\u00a0⭐';
    if (d.cur === 'USDT' || d.cur === 'SOL' || d.cur === 'TON') return n.toLocaleString(L, { maximumFractionDigits: d.cur === 'USDT' ? 2 : n < 1 ? 4 : 2 }) + '\u00a0' + d.cur;
    try { return n.toLocaleString(L, { style: 'currency', currency: d.cur, currencyDisplay: 'narrowSymbol', minimumFractionDigits: 0, maximumFractionDigits: Number.isInteger(n) ? 0 : 2 }); } catch (e) { return n + '\u00a0' + d.cur; }
  }
  // текст, где вместо эмодзи ⭐ — своя пиксельная звезда
  function put(node, text) { node.textContent = ''; String(text).split('⭐').forEach((t, i) => { if (i) { const s = el('i', null, 'ist'); s.setAttribute('role', 'img'); s.setAttribute('aria-label', '⭐'); node.append(s); } node.append(t); }); return node; }
  async function copy(t) { try { await navigator.clipboard.writeText(t); return true; } catch (e) { const a = document.createElement('textarea'); a.value = t; a.style.cssText = 'position:fixed;opacity:0'; document.body.append(a); a.select(); let ok = false; try { ok = document.execCommand('copy'); } catch (x) {} a.remove(); return ok; } }
  window.Don = { api, el, sum, put, copy, key: () => new URLSearchParams(location.hash.slice(1)).get('k') || '' };
})();
