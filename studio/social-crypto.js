/* YOMP: шифрование личных сообщений прямо в браузере (16 дек).
   Ключ — ECDH P-256 на устройстве человека. Каждое сообщение шифруется своим случайным ключом AES-GCM,
   а этот ключ — общим ключом пары (ECDH → HKDF). Сервер видит только шифр.
   Для жалобы человек открывает серверу ключ ОДНОГО сообщения — остальная переписка остаётся закрытой.
   Тот же файл лежит в office-dreams/test/social-crypto.js (тесты сервера) — держать одинаковыми. */
(function (root) {
  'use strict';
  const C = (typeof globalThis !== 'undefined' && globalThis.crypto) || root.crypto;
  const S = C.subtle;
  const te = new TextEncoder(), td = new TextDecoder();
  const b64 = (buf) => {
    const u = new Uint8Array(buf); let s = '';
    for (let i = 0; i < u.length; i++) s += String.fromCharCode(u[i]);
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  };
  const unb64 = (s) => {
    s = String(s).replace(/-/g, '+').replace(/_/g, '/'); while (s.length % 4) s += '=';
    const b = atob(s), u = new Uint8Array(b.length);
    for (let i = 0; i < b.length; i++) u[i] = b.charCodeAt(i);
    return u;
  };
  const EC = { name: 'ECDH', namedCurve: 'P-256' };

  async function newKey() {   // → { pk, jwk } (jwk — секрет, хранится только на устройстве)
    const kp = await S.generateKey(EC, true, ['deriveBits']);
    return { pk: b64(await S.exportKey('raw', kp.publicKey)), jwk: await S.exportKey('jwk', kp.privateKey) };
  }
  async function pkOf(jwk) {   // открытый ключ из секретного (x, y лежат в jwk)
    const pub = await S.importKey('jwk', { kty: 'EC', crv: 'P-256', x: jwk.x, y: jwk.y, ext: true }, EC, true, []);
    return b64(await S.exportKey('raw', pub));
  }
  const pairCache = new Map();
  async function pairKey(jwk, otherPk) {
    const id = jwk.x + '|' + otherPk;
    if (pairCache.has(id)) return pairCache.get(id);
    const p = (async () => {
      const mine = await S.importKey('jwk', jwk, EC, false, ['deriveBits']);
      const theirs = await S.importKey('raw', unb64(otherPk), EC, false, []);
      const bits = await S.deriveBits({ name: 'ECDH', public: theirs }, mine, 256);
      const hk = await S.importKey('raw', bits, 'HKDF', false, ['deriveKey']);
      return S.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: new Uint8Array(0), info: te.encode('yomp-dm-v1') }, hk, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
    })();
    pairCache.set(id, p);
    return p;
  }
  async function seal(jwk, otherPk, text) {   // → { c, iv, w, wiv }
    const k = C.getRandomValues(new Uint8Array(32)), iv = C.getRandomValues(new Uint8Array(12)), wiv = C.getRandomValues(new Uint8Array(12));
    const mk = await S.importKey('raw', k, 'AES-GCM', false, ['encrypt']);
    const c = await S.encrypt({ name: 'AES-GCM', iv }, mk, te.encode(String(text)));
    const w = await S.encrypt({ name: 'AES-GCM', iv: wiv }, await pairKey(jwk, otherPk), k);
    return { c: b64(c), iv: b64(iv), w: b64(w), wiv: b64(wiv) };
  }
  async function msgKey(jwk, otherPk, box) {   // ключ одного сообщения (для чтения и для жалобы)
    const k = await S.decrypt({ name: 'AES-GCM', iv: unb64(box.wiv) }, await pairKey(jwk, otherPk), unb64(box.w));
    return b64(k);
  }
  async function open(jwk, otherPk, box) {   // → текст или null
    try {
      const k = await msgKey(jwk, otherPk, box);
      const mk = await S.importKey('raw', unb64(k), 'AES-GCM', false, ['decrypt']);
      return td.decode(await S.decrypt({ name: 'AES-GCM', iv: unb64(box.iv) }, mk, unb64(box.c)));
    } catch (e) { return null; }
  }
  // SHA-256 без async: «работа» — сотни тысяч хэшей, через crypto.subtle на телефоне это было бы в разы дольше
  const K256 = new Uint32Array([0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2]);
  const W = new Uint32Array(64);
  function sha256first(m, n) {   // m — уже дополненное сообщение длиной n (кратно 64) → первые два слова хэша
    let h0 = 0x6a09e667, h1 = 0xbb67ae85, h2 = 0x3c6ef372, h3 = 0xa54ff53a, h4 = 0x510e527f, h5 = 0x9b05688c, h6 = 0x1f83d9ab, h7 = 0x5be0cd19;
    for (let o = 0; o < n; o += 64) {
      for (let i = 0; i < 16; i++) W[i] = (m[o + i * 4] << 24) | (m[o + i * 4 + 1] << 16) | (m[o + i * 4 + 2] << 8) | m[o + i * 4 + 3];
      for (let i = 16; i < 64; i++) {
        const a = W[i - 15], b = W[i - 2];
        const s0 = ((a >>> 7) | (a << 25)) ^ ((a >>> 18) | (a << 14)) ^ (a >>> 3), s1 = ((b >>> 17) | (b << 15)) ^ ((b >>> 19) | (b << 13)) ^ (b >>> 10);
        W[i] = (W[i - 16] + s0 + W[i - 7] + s1) | 0;
      }
      let a = h0, b = h1, c = h2, d = h3, e = h4, f = h5, g = h6, h = h7;
      for (let i = 0; i < 64; i++) {
        const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7)), ch = (e & f) ^ (~e & g);
        const t1 = (h + S1 + ch + K256[i] + W[i]) | 0;
        const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10)), mj = (a & b) ^ (a & c) ^ (b & c);
        const t2 = (S0 + mj) | 0;
        h = g; g = f; f = e; e = (d + t1) | 0; d = c; c = b; b = a; a = (t1 + t2) | 0;
      }
      h0 = (h0 + a) | 0; h1 = (h1 + b) | 0; h2 = (h2 + c) | 0; h3 = (h3 + d) | 0; h4 = (h4 + e) | 0; h5 = (h5 + f) | 0; h6 = (h6 + g) | 0; h7 = (h7 + h) | 0;
    }
    return [h0 >>> 0, h1 >>> 0];
  }
  async function pow(acc, pk, bits, onStep) {   // «работа» браузера при входе в общение (защита от штамповки аккаунтов)
    const pre = te.encode('yomp:' + acc + ':' + pk + ':');
    let len = 0, m = null, n64 = 0;
    for (let n = 0; ; n++) {
      const nonce = n.toString(36);
      if (nonce.length !== len) {   // новая длина — новый буфер с дополнением (раз в десятки тысяч шагов)
        len = nonce.length; const l = pre.length + len; n64 = ((l + 9 + 63) >> 6) << 6; m = new Uint8Array(n64);
        m.set(pre); m[l] = 0x80; const bl = l * 8; m[n64 - 4] = bl >>> 24; m[n64 - 3] = bl >>> 16; m[n64 - 2] = bl >>> 8; m[n64 - 1] = bl & 255;
      }
      for (let i = 0; i < len; i++) m[pre.length + i] = nonce.charCodeAt(i);
      const r = sha256first(m, n64);
      const z = r[0] ? Math.clz32(r[0]) : 32 + Math.clz32(r[1]);
      if (z >= bits) return nonce;
      if (n % 20000 === 19999) { if (onStep) onStep(n); await new Promise((res) => setTimeout(res, 0)); }
    }
  }
  // код восстановления: аккаунт + секретный ключ одной строкой (показывается только владельцу)
  const backup = (id, key, jwk) => 'YOMP1-' + b64(te.encode(JSON.stringify({ i: id, k: key, d: jwk.d, x: jwk.x, y: jwk.y })));
  function restore(code) {
    try {
      const m = /^YOMP1-([A-Za-z0-9_-]+)$/.exec(String(code).trim().replace(/\s+/g, ''));
      const o = JSON.parse(td.decode(unb64(m[1])));
      if (!/^[A-Za-z0-9_-]{12}$/.test(o.i) || !/^[A-Za-z0-9_-]{20,64}$/.test(o.k) || !o.d || !o.x || !o.y) return null;
      return { id: o.i, key: o.k, jwk: { kty: 'EC', crv: 'P-256', d: o.d, x: o.x, y: o.y, ext: true, key_ops: ['deriveBits'] } };
    } catch (e) { return null; }
  }
  // код безопасности пары (16 дек): 30 цифр из обоих открытых ключей. У обоих людей он одинаковый; если сервер подменит ключ —
  // цифры не совпадут. Сверяют при встрече или в другом мессенджере.
  async function safety(pkA, pkB) {
    let h = te.encode('yomp-safety-v1|' + [String(pkA), String(pkB)].sort().join('|'));
    for (let i = 0; i < 1024; i++) h = new Uint8Array(await S.digest('SHA-256', h));
    let out = [];
    for (let i = 0; i < 6; i++) { const n = ((h[i * 5] * 2 ** 32) + ((h[i * 5 + 1] << 24) >>> 0) + (h[i * 5 + 2] << 16) + (h[i * 5 + 3] << 8) + h[i * 5 + 4]) % 100000; out.push(String(n).padStart(5, '0')); }
    return out.join(' ');
  }
  // PIN на устройстве (16 дек): секретный ключ лежит в памяти браузера зашифрованным ключом из PIN (PBKDF2 600 000 шагов),
  // чтобы украденный или чужой телефон не открыл переписку.
  const PIN_ITER = 600000;
  async function pinKey(pin, salt, iter) {
    const base = await S.importKey('raw', te.encode(String(pin)), 'PBKDF2', false, ['deriveKey']);
    return S.deriveKey({ name: 'PBKDF2', hash: 'SHA-256', salt, iterations: iter }, base, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  }
  async function lockWith(key, salt, iter, obj) {   // → { s, n, iv, c }
    const iv = C.getRandomValues(new Uint8Array(12));
    const c = await S.encrypt({ name: 'AES-GCM', iv }, key, te.encode(JSON.stringify(obj)));
    return { s: b64(salt), n: iter, iv: b64(iv), c: b64(c) };
  }
  async function pinLock(pin, obj) {   // → { lock, key } — key держим в памяти, пока открыто (чтобы пересохранять без PIN)
    const salt = C.getRandomValues(new Uint8Array(16)), key = await pinKey(pin, salt, PIN_ITER);
    return { lock: await lockWith(key, salt, PIN_ITER, obj), key };
  }
  async function pinOpen(pin, lock) {   // → { obj, key } или null (неверный PIN)
    try {
      const key = await pinKey(pin, unb64(lock.s), lock.n || PIN_ITER);
      const out = await S.decrypt({ name: 'AES-GCM', iv: unb64(lock.iv) }, key, unb64(lock.c));
      return { obj: JSON.parse(td.decode(out)), key };
    } catch (e) { return null; }
  }
  const pinReseal = (key, lock, obj) => lockWith(key, unb64(lock.s), lock.n || PIN_ITER, obj);
  // 16 дек: ключ голосового звонка — из тех же ключей, что и переписка, плюс случайные числа обеих сторон (свой ключ на каждый звонок)
  async function callKey(jwk, otherPk, na, nb) {
    const mine = await S.importKey('jwk', jwk, EC, false, ['deriveBits']);
    const theirs = await S.importKey('raw', unb64(otherPk), EC, false, []);
    const bits = await S.deriveBits({ name: 'ECDH', public: theirs }, mine, 256);
    const hk = await S.importKey('raw', bits, 'HKDF', false, ['deriveKey']);
    return S.deriveKey({ name: 'HKDF', hash: 'SHA-256', salt: te.encode(String(na) + '.' + String(nb)), info: te.encode('yomp-call-v1') }, hk, { name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  }
  const forget = () => pairCache.clear();   // при блокировке — забыть ключи пар из памяти
  const api = { newKey, pkOf, seal, open, msgKey, pow, backup, restore, safety, pinLock, pinOpen, pinReseal, forget, callKey };
  if (typeof module !== 'undefined' && module.exports) module.exports = api; else root.YCrypt = api;
})(typeof self !== 'undefined' ? self : this);
