const { chromium } = require('playwright');
const fs = require('fs');
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const b = await chromium.launch();
  const ctx = await b.newContext({ locale: 'ru-RU' });
  await ctx.route('**/*', r => {
    const u = r.request().url(), t = r.request().resourceType();
    if (['image','font','media'].includes(t) || !/^https:\/\/hh\.ru\//.test(u)) return r.abort();
    return r.continue();
  });
  const p = await ctx.newPage();
  const ids = new Map();
  for (const q of ['1С программист', '1С разработчик']) {
    for (let page = 0; page < 10 && ids.size < 260; page++) {
      const url = `https://hh.ru/search/vacancy?text=${encodeURIComponent(q)}&area=113&search_field=name&page=${page}`;
      await p.goto(url, { timeout: 60000, waitUntil: 'domcontentloaded' });
      const links = await p.$$eval('a[data-qa="serp-item__title"]', es => es.map(e => e.href));
      if (!links.length) break;
      for (const l of links) { const m = l.match(/vacancy\/(\d+)/); if (m && !ids.has(m[1])) ids.set(m[1], q); }
      console.error(q, page, links.length, ids.size);
      await sleep(1500);
    }
  }
  const out = [];
  for (const [id, q] of ids) {
    try {
      await p.goto(`https://hh.ru/vacancy/${id}`, { timeout: 60000, waitUntil: 'domcontentloaded' });
      const d = await p.evaluate(() => {
        const t = s => (document.querySelector(s)?.innerText || '').trim();
        return {
          title: t('[data-qa="vacancy-title"]'),
          salary: t('[data-qa="vacancy-salary"]'),
          experience: t('[data-qa="vacancy-experience"]'),
          employment: t('[data-qa="common-employment-text"]') || t('[data-qa="vacancy-view-employment-mode"]'),
          schedule: t('[data-qa="work-formats-text"]') || t('[data-qa="work-schedule-by-days-text"]'),
          company: t('[data-qa="vacancy-company-name"]'),
          location: t('[data-qa="vacancy-view-location"]') || t('[data-qa="vacancy-view-raw-address"]'),
          skills: [...document.querySelectorAll('[data-qa="skills-element"]')].map(e => e.innerText.trim()),
          description: t('[data-qa="vacancy-description"]'),
        };
      });
      out.push({ id, query: q, ...d });
      if (out.length % 20 === 0) { console.error('vac', out.length); fs.writeFileSync('hh/vacancies.json', JSON.stringify(out, null, 1)); }
    } catch (e) { console.error('fail', id, e.message); }
    await sleep(1200);
  }
  fs.writeFileSync('hh/vacancies.json', JSON.stringify(out, null, 1));
  console.error('done', out.length);
  await b.close();
})();
