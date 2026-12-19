// Проверка assets/hh_apply.js на макетах страниц hh.ru (разметка data-qa как в таблице селекторов).
// Запуск: node test_hh_apply.js  (нужен playwright). Сеть не используется: запросы к hh.ru подменяются.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '../../app/src/main/assets');
const script = fs.readFileSync(path.join(root, 'hh_apply.js'), 'utf8');
const cfg = fs.readFileSync(path.join(root, 'hh_selectors.json'), 'utf8');

const page = (body, js = '') => `<!doctype html><html><body><h1 data-qa="vacancy-title">Android</h1>${body}<script>${js}</script></body></html>`;
const applyBtn = '<a data-qa="vacancy-response-link-top" href="#" id="apply">Откликнуться</a>';
const popupForm = `<div data-qa="vacancy-response-popup-form" role="dialog">
  <label><input type="radio" name="resumeId" value="aaa111aaa111aaa111aa" checked>Тестировщик</label>
  <label><input type="radio" name="resumeId" value="bbb222bbb222bbb222bb">Android-разработчик</label>
  <button data-qa="add-cover-letter" id="tg">Добавить сопроводительное</button>
  <div id="lt"></div>
  <button data-qa="vacancy-response-submit-popup" id="sb">Откликнуться</button></div>`;
const formJs = `
document.getElementById('apply').onclick = e => { e.preventDefault(); document.getElementById('slot').innerHTML = window.POPUP; bind(); };
function bind(){
  const tg=document.getElementById('tg'); if(tg) tg.onclick=()=>{document.getElementById('lt').innerHTML='<textarea data-qa="vacancy-response-popup-form-letter-input"></textarea>'; tg.remove();};
  const sb=document.getElementById('sb'); if(sb) sb.onclick=()=>{ window.SENT={resume:[...document.querySelectorAll('input[type=radio]')].find(r=>r.checked).value, letter:(document.querySelector('textarea')||{}).value}; document.getElementById('slot').innerHTML='<div data-qa="vacancy-response-success-standard-notification">Резюме доставлено</div>'; };
}`;

const cases = [
  { name: 'auto: обычный отклик с письмом и выбором резюме', expect: 'SENT', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify(popupForm)};` + formJs),
    check: s => s.SENT && s.SENT.resume === 'bbb222bbb222bbb222bb' && s.SENT.letter === 'Здравствуйте!' },
  { name: 'один тап: заполнено, ждём пользователя', expect: 'READY', opts: { mode: 'onetap' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify(popupForm)};` + formJs),
    check: s => !s.SENT && s.ta === 'Здравствуйте!' },
  { name: 'тест в окне отклика → пропуск', expect: 'SKIPPED_TEST', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify('<div role="dialog" data-qa="vacancy-response-popup-form"><div data-qa="task-question">Вопрос 1</div><button data-qa="vacancy-response-submit-popup" id="sb">Отправить</button></div>')};` + formJs),
    check: s => !s.SENT },
  { name: 'тест по тексту окна → пропуск', expect: 'SKIPPED_TEST', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify('<div role="dialog">Для отклика необходимо пройти тест работодателя<button data-qa="vacancy-response-submit-popup" id="sb">Ок</button></div>')};` + formJs),
    check: s => !s.SENT },
  { name: 'код ошибки test-required → пропуск', expect: 'SKIPPED_TEST', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify('<div role="dialog"><div data-qa-popup-error-code="test-required">Нужен тест</div></div>')};` + formJs) },
  { name: 'уже откликались', expect: 'ALREADY_APPLIED', opts: { mode: 'auto' },
    html: page('<div data-qa="vacancy-response-link-view-topic">Вы откликнулись</div>') },
  { name: 'капча', expect: 'CAPTCHA', opts: { mode: 'auto' },
    html: page('<img data-qa="account-captcha-picture" src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" width="100" height="40">' + applyBtn) },
  { name: 'другая страна, по умолчанию пропуск', expect: 'SKIPPED_RELOCATION', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify('<div role="dialog"><h2 data-qa="relocation-warning-title">Вакансия в другой стране</h2><button data-qa="relocation-warning-confirm">Всё равно откликнуться</button></div>')};` + formJs) },
  { name: 'другая страна, подтверждение → отклик', expect: 'SENT', opts: { mode: 'auto', relocation: 'confirm' },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify('<div role="dialog"><h2 data-qa="relocation-warning-title">Вакансия в другой стране</h2><button data-qa="relocation-warning-confirm" id="rc">Всё равно откликнуться</button></div>')}; window.FORM=${JSON.stringify(popupForm)};` + formJs +
      `document.addEventListener('click', e=>{ if(e.target.id==='rc'){ document.getElementById('slot').innerHTML=window.FORM; bind(); }});`) },
  { name: 'hh.ru отправил сразу, письмо прикладывается после', expect: 'SENT', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `document.getElementById('apply').onclick=e=>{e.preventDefault(); document.getElementById('slot').innerHTML='<div>Резюме доставлено</div><button data-qa="responded-success-attach-cover-letter" id="al">Приложить письмо</button>'; document.getElementById('al').onclick=()=>{document.getElementById('slot').innerHTML+='<textarea data-qa="vacancy-response-popup-form-letter-input"></textarea><button data-qa="vacancy-response-letter-submit" id="ls">Отправить</button>'; document.getElementById('ls').onclick=()=>{window.SENT={letter:document.querySelector('textarea').value};};};};`),
    check: s => s.SENT && s.SENT.letter === 'Здравствуйте!' },
  { name: 'отклик на сайте работодателя', expect: 'EXTERNAL', opts: { mode: 'auto' },
    html: page(applyBtn + '<div id="slot"></div>', `document.getElementById('apply').onclick=e=>{e.preventDefault(); document.getElementById('slot').innerHTML='<div data-qa="magritte-alert">Отклик на сайте работодателя <button data-qa="vacancy-response-link-advertising-cancel">Отмена</button></div>';};`) },
  { name: 'неизвестный экран → UNKNOWN (стоп)', expect: 'UNKNOWN', opts: { mode: 'auto', timeoutMs: 4000 },
    html: page(applyBtn, `document.getElementById('apply').onclick=e=>e.preventDefault();`) },
  { name: 'обязательное письмо без поля → UNKNOWN', expect: 'UNKNOWN', opts: { mode: 'auto', letterRequired: true, timeoutMs: 6000 },
    html: page(applyBtn + '<div id="slot"></div>', `window.POPUP=${JSON.stringify('<div data-qa="vacancy-response-popup-form" role="dialog"><button data-qa="vacancy-response-submit-popup" id="sb">Откликнуться</button></div>')};` + formJs),
    check: s => !s.SENT },
];

(async () => {
  const b = await chromium.launch();
  let fail = 0;
  for (const c of cases) {
    const ctx = await b.newContext();
    const p = await ctx.newPage();
    await p.route('**/*', r => r.fulfill({ contentType: 'text/html; charset=utf-8', body: c.html }));
    await p.goto('https://hh.ru/vacancy/1');
    const opts = Object.assign({ resumeHash: 'bbb222bbb222bbb222bb', resumeTitle: 'Android-разработчик', letter: 'Здравствуйте!', relocation: 'skip', timeoutMs: 10000 }, c.opts);
    const r = await p.evaluate(async ([s, cfg, o]) => { eval(s); return await window.hhApply(JSON.parse(cfg), o); }, [script, cfg, opts]);
    const state = await p.evaluate(() => ({ SENT: window.SENT, ta: (document.querySelector('textarea') || {}).value }));
    const ok = r.status === c.expect && (!c.check || c.check(state));
    if (!ok) fail++;
    console.log(`${ok ? 'OK  ' : 'FAIL'} ${c.name}: ${r.status}${r.detail ? ' (' + r.detail + ')' : ''}${ok ? '' : ' state=' + JSON.stringify(state)}`);
    await ctx.close();
  }
  // Мобильный сценарий: «Откликнуться» ведёт на отдельную страницу формы, после отправки — назад на вакансию.
  // Сценарий перезапускается после каждой загрузки страницы (как ApplyController в приложении).
  const navCases = [
    { name: 'моб.: отдельная страница формы, письмо без data-qa, кнопка по тексту', expect: 'SENT', letter: 'Здравствуйте!', test: false },
    { name: 'моб.: на странице формы тест → пропуск', expect: 'SKIPPED_TEST', letter: '', test: true },
  ];
  for (const c of navCases) {
    const ctx = await b.newContext();
    const p = await ctx.newPage();
    const posts = [];
    await p.exposeFunction('__hhPost', s => { if (process.env.DBG) console.log('   post:', s.slice(0, 120)); posts.push(JSON.parse(s)); });
    await p.exposeFunction('__hhLog', m => { if (process.env.DBG) console.log('   js:', m); });
    await p.addInitScript(() => { window.HhBridge = { post: s => window.__hhPost(s), log: s => window.__hhLog(s) }; });
    let sent = null;
    await p.route('**/*', async r => {
      const u = new URL(r.request().url());
      // Ответ на отправку формы — сразу страница «Вы откликнулись» (redirect из route не перехватывается).
      if (r.request().method() === 'POST') { sent = r.request().postData(); return r.fulfill({ contentType: 'text/html; charset=utf-8', body: page('<div>Вы откликнулись</div><a href="/applicant/negotiations">Чат</a>') }); }
      if (u.pathname === '/vacancy/1' && u.searchParams.get('done')) return r.fulfill({ contentType: 'text/html; charset=utf-8', body: page('<div>Вы откликнулись</div><a href="/applicant/negotiations">Чат</a>') });
      if (u.pathname === '/vacancy/1') return r.fulfill({ contentType: 'text/html; charset=utf-8', body: page('<header><input type="text" name="text" placeholder="Поиск"><input type="checkbox" name="remember"></header><a data-qa="vacancy-response-link-top" href="/applicant/vacancy_response?vacancyId=1">Откликнуться</a><div data-qa="vacancy-response-question">Какой график?</div>') });
      if (u.pathname === '/applicant/vacancy_response') return r.fulfill({ contentType: 'text/html; charset=utf-8', body: page(
        '<header><input type="text" name="text"></header><form method="post" action="/applicant/vacancy_response?vacancyId=1">' +
        '<label><input type="radio" name="resume_hash" value="aaa111aaa111aaa111aa" checked>Тестировщик</label>' +
        '<label><input type="radio" name="resume_hash" value="bbb222bbb222bbb222bb">Android-разработчик</label>' +
        (c.test ? '<div data-qa="task-body"><p>Вопрос работодателя</p><textarea name="task_1"></textarea></div>' : '') +
        '<textarea name="letter"></textarea><button type="submit">Откликнуться</button></form>') });
      return r.fulfill({ body: '' });
    });
    const cfgObj = JSON.parse(cfg);
    const run = async (clicked) => p.evaluate(([s, cf, o]) => { eval(s); window.hhApply(cf, o); }, [script, cfgObj,
      { mode: 'auto', resumeHash: 'bbb222bbb222bbb222bb', resumeTitle: 'Android-разработчик', letter: c.letter || undefined, relocation: 'skip', clickedApply: clicked, timeoutMs: 8000 }]).catch(() => {});
    let clickedOnce = false;
    p.on('load', () => { if (clickedOnce && !posts.length) run(true); });
    await p.goto('https://hh.ru/vacancy/1');
    clickedOnce = true;
    await run(false);
    for (let i = 0; i < 80 && !posts.length; i++) await p.waitForTimeout(250);
    const r = posts[0] || { status: 'NO_RESULT' };
    const ok = r.status === c.expect && (c.expect !== 'SENT' || (sent && sent.includes('resume_hash=bbb222') && sent.includes('letter=')));
    if (!ok) fail++;
    console.log(`${ok ? 'OK  ' : 'FAIL'} ${c.name}: ${r.status}${r.detail ? ' (' + r.detail + ')' : ''}${ok ? '' : ' sent=' + sent}`);
    await ctx.close();
  }

  await b.close();
  console.log(fail ? `${fail} FAILED` : 'all passed');
  process.exit(fail ? 1 : 0);
})();
