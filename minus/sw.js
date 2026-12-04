/* «Минусовка»: сервис-воркер даёт странице «изоляцию» (заголовки COOP/COEP) — без неё нейросеть в браузере считает в один поток, с ней — на всех ядрах телефона.
   GitHub Pages сам такие заголовки не ставит. Плюс кэш оболочки приложения (работает и без сети, кроме первой загрузки нейросети). */
const CACHE = 'minus-shell-v1';
self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (e) => e.waitUntil(self.clients.claim()));
self.addEventListener('fetch', (e) => {
  const r = e.request; if (r.cache === 'only-if-cached' && r.mode !== 'same-origin') return;
  e.respondWith(fetch(r).then((res) => {
    if (res.status === 0) return res;
    const h = new Headers(res.headers); h.set('Cross-Origin-Embedder-Policy', 'credentialless'); h.set('Cross-Origin-Opener-Policy', 'same-origin'); h.set('Cross-Origin-Resource-Policy', 'cross-origin');
    return new Response(res.body, { status: res.status, statusText: res.statusText, headers: h });
  }).catch(() => caches.match(r)));
});
