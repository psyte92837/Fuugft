const { chromium } = require('playwright');
const fs = require('fs');
const sleep = ms => new Promise(r => setTimeout(r, ms));
(async () => {
  const b = await chromium.launch(); const ctx = await b.newContext({ locale: 'ru-RU' });
  await ctx.route('**/*', r => (['image','font','media','stylesheet'].includes(r.request().resourceType()) || !/^https:\/\/hh\.ru\//.test(r.request().url())) ? r.abort() : r.continue());
  const p = await ctx.newPage();
  const T = encodeURIComponent('(1С OR 1C) AND (программист OR разработчик OR developer)');
  const seen = new Map();
  const run = async (label, extra) => {
    let total = 0;
    for (let page = 0; page < 60; page++) {
      try { await p.goto(`https://hh.ru/search/vacancy?text=${T}&search_field=name&search_period=30&order_by=publication_time${extra}&page=${page}`, { timeout: 60000, waitUntil: 'domcontentloaded' }); }
      catch (e) { await sleep(5000); continue; }
      const items = await p.$$eval('a[data-qa="serp-item__title"]', es => es.map(e => e.href));
      if (!items.length) break;
      for (const l of items) { const m = l.match(/vacancy\/(\d+)/); if (m && !seen.has(m[1])) { seen.set(m[1], { id: m[1], split: label }); total++; } }
      await sleep(1000 + Math.random() * 1500);
    }
    console.log(label, 'new', total, 'pool', seen.size);
  };
  for (const x of JSON.parse(fs.readFileSync('hh2/pool.json'))) seen.set(x.id, x);
  for (const e of ['noExperience', 'between1And3', 'between3And6', 'moreThan6']) {
    for (const w of ['REMOTE', 'HYBRID', 'ON_SITE']) await run(`exp:${e}+wf:${w}`, `&experience=${e}&work_format=${w}`);
    await run(`exp:${e}+area:1`, `&experience=${e}&area=1`);
    await run(`exp:${e}+order:salary`, `&experience=${e}&order_by=salary_desc`);
  }
  fs.writeFileSync('hh2/pool.json', JSON.stringify([...seen.values()]));
  console.log('POOL', seen.size);
  await b.close();
})();
