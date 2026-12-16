/* 16 дек: язык сайта. Выбранный на переключателе язык помнится (yg_lang) — догружаем его перевод, даже если браузер на другом языке.
   Встроенный загрузчик в index.html грузит переводы по языку браузера; этот файл добавляет язык, выбранный вручную. */
(function () {
  var q = (/[?&]lang=([a-z]{2})/.exec(location.search) || [])[1], s = null;
  try { s = localStorage.getItem('yg_lang'); } catch (e) {}
  var w = q || s; if (!w) return;
  var W = window.WORLD || {}, U = typeof UI !== 'undefined' && UI.nav_projects ? UI.nav_projects : {};
  if (/^(de|es|fr|it|pt)$/.test(w) && !W[w]) document.write('<script src="i18n-world1.js?v=4"><\/script>');
  if (/^(pl|tr|zh|ja|ko)$/.test(w) && !W[w]) document.write('<script src="i18n-world2.js?v=4"><\/script>');
  if (/^(kk|be|ky|uz|tg|tk|hy|az|ro)$/.test(w) && !U[w]) document.write('<script src="i18n-cis.js?v=22"><\/script>');
})();
