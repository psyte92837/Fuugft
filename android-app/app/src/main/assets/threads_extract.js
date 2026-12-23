// Посты из выдачи поиска Threads (threads.com/search). Без нажатий: только чтение страницы.
(function () {
  try {
    var re = /\/@([^\/?#]+)\/post\/([A-Za-z0-9_-]+)/;
    var tl = [], all = document.querySelectorAll('a[href*="/post/"]');
    for (var i = 0; i < all.length; i++) if (all[i].querySelector('time') && re.test(all[i].getAttribute('href') || '')) tl.push(all[i]);
    // Общий контейнер ленты: наименьший предок всех ссылок-времени; пост — его прямой потомок с этой ссылкой.
    var lca = tl.length > 1 ? tl[0].parentElement : null;
    while (lca && !tl.every(function (a) { return lca.contains(a); })) lca = lca.parentElement;
    var out = [], seenId = {}, seenItem = [];
    for (var k = 0; k < tl.length; k++) {
      var a = tl[k], m = (a.getAttribute('href') || '').match(re);
      var item = a;
      if (lca) { while (item.parentElement && item.parentElement !== lca) item = item.parentElement; }
      else { var c = a; for (var n = 0; n < 12 && c.parentElement; n++) { c = c.parentElement; item = c; } }
      if (seenItem.indexOf(item) >= 0 || seenId[m[2]]) continue; // цитата внутри уже взятого поста
      seenItem.push(item); seenId[m[2]] = 1;
      var t = a.querySelector('time');
      out.push({ id: m[2], user: decodeURIComponent(m[1]), time: t.getAttribute('datetime') || '', text: (item.innerText || '').slice(0, 5000) });
    }
    var body = (document.body && document.body.innerText) || '';
    var login = out.length === 0 && (/\/login/.test(location.pathname) || /(Log in|Войти|Sign up|Зарегистрироваться|Continue with Instagram|Продолжить с Instagram)/i.test(body));
    return JSON.stringify({ posts: out, login: login, url: location.href, title: document.title, body: body.slice(0, 300) });
  } catch (e) {
    return JSON.stringify({ error: String(e) });
  }
})()
