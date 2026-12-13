// Phase 1: pool of vacancy ids (last 30 days, ordered by publication time); Phase 2: stratified random sample; Phase 3: fetch full vacancy state.
const { chromium } = require('playwright');
const fs = require('fs');
const OUT = 'hh2';
const sleep = ms => new Promise(r => setTimeout(r, ms));
const jitter = (a, b) => sleep(a + Math.random() * (b - a));
const TARGET = 100000;
(async () => {
  const b = await chromium.launch();
  const ctx = await b.newContext({ locale: 'ru-RU' });
  await ctx.route('**/*', r => (['image','font','media','stylesheet'].includes(r.request().resourceType()) || !/^https:\/\/hh\.ru\//.test(r.request().url())) ? r.abort() : r.continue());
  const p = await ctx.newPage();
  const state = async () => p.evaluate(() => { const t = document.querySelector('#HH-Lux-InitialState'); return t ? t.innerHTML : null; });

  const sample = JSON.parse(fs.readFileSync(`${OUT}/pool.json`)).map(x => ({ id: x.id, q: x.split, rank: null }));
  for (let i = sample.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [sample[i], sample[j]] = [sample[j], sample[i]]; }
  // Phase 3
  const outFile = `${OUT}/vacancies.jsonl`;
  const done = new Set(fs.existsSync(outFile) ? fs.readFileSync(outFile, 'utf8').trim().split('\n').filter(Boolean).map(l => JSON.parse(l).id) : []);
  let ok = done.size;
  for (const it of sample) {
    if (ok >= TARGET) break;
    if (done.has(it.id)) continue;
    try {
      await p.goto(`https://hh.ru/vacancy/${it.id}`, { timeout: 60000, waitUntil: 'domcontentloaded' });
      const raw = await state();
      if (!raw) { console.log('nostate', it.id); await jitter(3000, 6000); continue; }
      const st = JSON.parse(raw);
      const vf = st.vacancyView && st.vacancyView.vacancyFull;
      if (!vf || !vf.vacancy) { console.log('novac', it.id); continue; }
      const descText = await p.$eval('[data-qa="vacancy-description"]', e => e.innerText).catch(() => '');
      const rec = { id: it.id, query: it.q, rank: it.rank, scrapedAt: new Date().toISOString(), descText,
        vacancy: vf.vacancy, extra: vf.extraVacancyFields, area: st.vacancyView.area,
        happyJob: st.vacancyView.happyJobCertificateLevel, ldjson: st.applicationLdJSON || null };
      fs.appendFileSync(outFile, JSON.stringify(rec) + '\n');
      ok++; if (ok % 25 === 0) console.log('vac', ok);
    } catch (e) { console.log('fail', it.id, e.message.slice(0, 100)); await jitter(4000, 8000); }
    await jitter(1500, 3500);
  }
  console.log('done', ok);
  await b.close();
})();
