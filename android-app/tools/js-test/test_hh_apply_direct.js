// Проверка assets/hh_apply_direct.js: ответы hh.ru подменяются, сеть не используется.
// Запуск: node test_hh_apply_direct.js  (нужен playwright).
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const script = fs.readFileSync(path.join(__dirname, '../../app/src/main/assets/hh_apply_direct.js'), 'utf8');

const J = (status, obj) => ({ status, contentType: 'application/json', body: JSON.stringify(obj) });
const cases = [
  { name: 'обычный отклик', get: J(200, { type: 'quickResponse' }), post: J(200, { topic_id: '555', chat_id: 1 }), expect: 'SENT', sent: true },
  { name: 'отклик с письмом', letter: 'Здравствуйте!', get: J(200, { type: 'modal' }), post: J(200, { topic_id: '556' }), expect: 'SENT', sent: true },
  { name: 'тест по проверке → без отправки', get: J(200, { type: 'test-required', redirect_uri: '/applicant/vacancy_response?vacancyId=1' }), expect: 'SKIPPED_TEST', sent: false },
  { name: 'уже откликались', get: J(200, { type: 'alreadyApplied' }), expect: 'ALREADY_APPLIED', sent: false },
  { name: 'нет входа', get: J(200, { type: 'need-login', redirect_uri: '/account/signup' }), expect: 'LOGIN', sent: false },
  { name: 'другая страна → пропуск', get: J(200, { type: 'modal', relocationWarning: { show: true } }), expect: 'SKIPPED_RELOCATION', sent: false },
  { name: 'другая страна + подтверждение → отклик', confirm: true, get: J(200, { type: 'modal', relocationWarning: { show: true } }), post: J(200, {}), expect: 'SENT', sent: true },
  { name: 'тест при отправке', get: J(200, { type: 'modal' }), post: J(400, { error: 'test-required' }), expect: 'SKIPPED_TEST', sent: true },
  { name: 'нужно письмо, письма нет', get: J(200, { type: 'modal' }), post: J(400, { error: 'letter-required' }), expect: 'SKIPPED_LETTER', sent: true },
  { name: 'дневной лимит', get: J(200, { type: 'modal' }), post: J(400, { error: 'negotiations-limit-exceeded' }), expect: 'LIMIT', sent: true },
  { name: 'капча', get: J(200, { type: 'modal' }), post: J(400, { hhcaptcha: { isBot: true } }), expect: 'CAPTCHA', sent: true },
  { name: 'вход истёк при отправке', get: J(200, { type: 'modal' }), post: J(403, { type: 'need-login' }), expect: 'LOGIN', sent: true },
  { name: 'ошибка сервера', get: J(200, { type: 'modal' }), post: { status: 502, contentType: 'text/html', body: '<html>Bad gateway</html>' }, expect: 'UNKNOWN', sent: true },
];

(async () => {
  const b = await chromium.launch();
  let fail = 0;
  for (const c of cases) {
    const ctx = await b.newContext();
    await ctx.addCookies([{ name: '_xsrf', value: 'tok%3D1', domain: 'hh.ru', path: '/' }]);
    const p = await ctx.newPage();
    let posted = null;
    await p.route('**/*', async r => {
      const u = new URL(r.request().url());
      if (u.pathname === '/applicant/vacancy_response/popup' && r.request().method() === 'GET') return r.fulfill(c.get);
      if (u.pathname === '/applicant/vacancy_response/popup' && r.request().method() === 'POST') {
        posted = { body: r.request().postData() || '', xsrf: r.request().headers()['x-xsrftoken'] };
        return r.fulfill(c.post);
      }
      return r.fulfill({ contentType: 'text/html', body: '<html><body>vacancy</body></html>' });
    });
    await p.exposeFunction('__post', s => { p.__res = JSON.parse(s); });
    await p.goto('https://hh.ru/vacancy/123');
    await p.evaluate(() => { window.HhBridge = { log: () => {}, post: s => window.__post(s) }; });
    await p.evaluate(([s, o]) => { eval(s); return window.hhApplyDirect(o); }, [script, { vacancyId: '123', resumeHash: 'bbb222', letter: c.letter, relocationConfirm: !!c.confirm }]);
    for (let i = 0; i < 20 && !p.__res; i++) await p.waitForTimeout(100);
    const r = p.__res || { status: 'NO_RESULT' };
    let ok = r.status === c.expect && !!posted === c.sent;
    if (ok && posted) {
      ok = posted.xsrf === 'tok=1' && posted.body.includes('name="vacancy_id"\r\n\r\n123') && posted.body.includes('name="resume_hash"\r\n\r\nbbb222')
        && posted.body.includes('name="letter"\r\n\r\n' + (c.letter || '') + '\r\n');
    }
    if (!ok) fail++;
    console.log(`${ok ? 'OK  ' : 'FAIL'} ${c.name}: ${r.status}${r.detail ? ' (' + r.detail + ')' : ''}${ok ? '' : ' posted=' + JSON.stringify(posted)}`);
    await ctx.close();
  }
  await b.close();
  console.log(fail ? `${fail} FAILED` : 'all passed');
  process.exit(fail ? 1 : 0);
})();
