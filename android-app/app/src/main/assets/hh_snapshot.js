/*
 * Снимок страницы hh.ru для диагностики изменений разметки.
 * hhSnapshot(selectors, extra) запускается асинхронно: результат — JSON-строка в window.__hhSnap,
 * готовность — window.__hhSnapDone. Ничего не нажимает и не отправляет.
 */
window.hhSnapshot = function (selectors, extra) {
  window.__hhSnapDone = false;
  window.__hhSnap = '';
  (async function () {
    var o = { url: location.href, title: document.title, readyState: document.readyState, userAgent: navigator.userAgent,
      viewport: innerWidth + 'x' + innerHeight, takenAt: new Date().toISOString() };
    var err = [];
    function vis(e) { var r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
    function txt(e) { return (e.innerText || e.value || e.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().slice(0, 120); }
    try { o.rendered = document.documentElement.outerHTML; } catch (e) { err.push('rendered: ' + e); }
    try { var t = document.querySelector('#HH-Lux-InitialState'); o.state = t ? t.innerHTML : null; } catch (e) { err.push('state: ' + e); }
    try {
      o.scripts = Array.prototype.map.call(document.scripts, function (s) {
        return s.src ? { src: s.src, type: s.type || '', async: s.async, defer: s.defer }
                     : { inline: true, type: s.type || '', id: s.id || '', length: s.text.length, head: s.text.slice(0, 300) };
      });
      o.stylesheets = Array.prototype.map.call(document.querySelectorAll('link[rel=stylesheet]'), function (l) { return l.href; });
      o.meta = Array.prototype.map.call(document.querySelectorAll('meta[name],meta[property]'), function (m) {
        return { name: m.getAttribute('name') || m.getAttribute('property'), content: (m.content || '').slice(0, 200) };
      });
    } catch (e) { err.push('scripts: ' + e); }
    try {
      var qa = {};
      document.querySelectorAll('[data-qa]').forEach(function (e) {
        e.getAttribute('data-qa').split(/\s+/).forEach(function (k) { if (k) qa[k] = (qa[k] || 0) + 1; });
      });
      o.dataQa = qa;
    } catch (e) { err.push('dataQa: ' + e); }
    try {
      o.clickable = Array.prototype.slice.call(document.querySelectorAll('button,a[data-qa],[role=button],input[type=submit]'), 0, 400)
        .map(function (e) { return { tag: e.tagName.toLowerCase(), qa: e.getAttribute('data-qa') || '', text: txt(e), href: (e.getAttribute('href') || '').slice(0, 150), visible: vis(e), disabled: !!e.disabled }; });
      o.forms = Array.prototype.map.call(document.forms, function (f) {
        return { name: f.getAttribute('name') || '', qa: f.getAttribute('data-qa') || '', action: f.getAttribute('action') || '', method: f.method,
          fields: Array.prototype.map.call(f.elements, function (e) { return { tag: e.tagName.toLowerCase(), type: e.type || '', name: e.name || '', qa: e.getAttribute('data-qa') || '' }; }) };
      });
      o.textareas = Array.prototype.map.call(document.querySelectorAll('textarea'), function (e) { return { name: e.name || '', qa: e.getAttribute('data-qa') || '', placeholder: e.placeholder || '' }; });
    } catch (e) { err.push('clickable: ' + e); }
    try {
      var sel = {};
      Object.keys(selectors || {}).forEach(function (k) {
        if (!Array.isArray(selectors[k])) return;
        sel[k] = selectors[k].map(function (s) {
          try { var n = document.querySelectorAll(s); return { selector: s, count: n.length, visible: Array.prototype.filter.call(n, vis).length }; }
          catch (e) { return { selector: s, error: String(e) }; }
        });
      });
      o.selectors = sel;
    } catch (e) { err.push('selectors: ' + e); }
    // Имена cookie (без значений) — чтобы видеть, есть ли вход и _xsrf.
    try { o.cookieNames = document.cookie.split(';').map(function (c) { return c.split('=')[0].trim(); }).filter(Boolean); } catch (e) { err.push('cookies: ' + e); }
    // Исходный HTML от сервера (до работы скриптов).
    try {
      var r = await fetch(location.href, { credentials: 'include', headers: { Accept: 'text/html' } });
      o.sourceStatus = r.status; o.source = await r.text();
    } catch (e) { err.push('source: ' + e); }
    // Дополнительный GET-запрос (например, предварительная проверка отклика — то же, что сайт делает при нажатии кнопки, без отправки).
    if (extra && extra.get) {
      try {
        var g = await fetch(extra.get, { credentials: 'include', headers: { Accept: 'application/json' } });
        o.extraGet = { url: extra.get, status: g.status, body: (await g.text()).slice(0, 200000) };
      } catch (e) { err.push('extraGet: ' + e); }
    }
    o.errors = err;
    window.__hhSnap = JSON.stringify(o);
    window.__hhSnapDone = true;
  })();
  return 'started';
};
