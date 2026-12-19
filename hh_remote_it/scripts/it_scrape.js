// Remote IT vacancies in Russia from hh.ru search result pages (no per-vacancy page needed).
const { chromium } = require('playwright'); const fs = require('fs');
const sleep = ms => new Promise(r => setTimeout(r, ms));
const roles = JSON.parse(fs.readFileSync('it/role_counts.json'));
const OUT = 'it/vacancies.json';
const all = fs.existsSync(OUT) ? new Map(JSON.parse(fs.readFileSync(OUT)).map(v => [v.id, v])) : new Map();
const EXP = ['noExperience', 'between1And3', 'between3And6', 'moreThan6'];
const pick = (v, roleId) => {
  const c = v.compensation || {}, ft = v.publicationTime || {};
  const arr = (x, k) => ((x || [])[0] || {})[k] || [];
  return { id: String(v.vacancyId), name: v.name, roleQuery: roleId,
    roles: arr(v.professionalRoleIds, 'professionalRoleId'), company: (v.company || {}).visibleName || (v.company || {}).name || '',
    companyId: (v.company || {})['@id'] || (v.company || {}).id || null, accredited: !!(v.company || {}).accreditedITEmployer,
    area: (v.area || {}).name, areaPath: (v.area || {}).path, experience: v.workExperience,
    from: c.from || null, to: c.to || null, currency: c.currencyCode || null, gross: c.gross ?? null, mode: c.mode || null,
    published: ft.$ || null, workFormats: arr(v.workFormats, 'workFormatsElement'), employmentForm: v.employmentForm,
    responses: v.totalResponsesCount ?? null, responsesRecent: v.responsesCount ?? null, internship: !!v.internship,
    acceptIncomplete: !!v.acceptIncompleteResumes, letterRequired: !!v['@responseLetterRequired'], hasTest: !!v.userTestPresent,
    labels: (v.extraLabels || []).map(x => x.id).concat((v.labels || []).map(x => x.id || x)) };
};
(async () => {
  const b = await chromium.launch(); const ctx = await b.newContext({ locale: 'ru-RU' });
  await ctx.route('**/*', r => (['image','font','media','stylesheet'].includes(r.request().resourceType()) || !/^https:\/\/hh\.ru\//.test(r.request().url())) ? r.abort() : r.continue());
  const p = await ctx.newPage();
  async function crawl(roleId, extra) {
    const got = new Set(); let total = null;
    for (let page = 0; page < 40; page++) {
      const url = `https://hh.ru/search/vacancy?work_format=REMOTE&area=113&professional_role=${roleId}${extra}&page=${page}`;
      let d;
      for (let t = 0; t < 3 && !d; t++) {
        try { await p.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 }); d = JSON.parse(await p.evaluate(() => document.querySelector('#HH-Lux-InitialState').innerHTML)); }
        catch (e) { console.log('retry', roleId, extra, page, e.message.slice(0, 80)); await sleep(8000); }
      }
      if (!d) break;
      const vs = d.vacancySearchResult; total = vs.totalResults;
      if (!vs.vacancies.length) break;
      for (const v of vs.vacancies) { const r = pick(v, roleId); got.add(r.id); if (!all.has(r.id)) all.set(r.id, r); }
      await sleep(1200 + Math.random() * 1500);
      if (got.size >= total) break;
    }
    return { got: got.size, total };
  }
  for (const r of roles) {
    let res = await crawl(r.id, '');
    console.log('role', r.id, r.title, res.got, '/', res.total, 'all', all.size);
    if (res.got < res.total * 0.97) {
      for (const e of EXP) {
        const s = await crawl(r.id, '&experience=' + e);
        console.log('  exp', e, s.got, '/', s.total, 'all', all.size);
        if (s.got < s.total * 0.97) for (const a of [1, 2]) { const t = await crawl(r.id, `&experience=${e}&area=${a}`); console.log('    area', a, t.got, '/', t.total, 'all', all.size); }
      }
    }
    fs.writeFileSync(OUT, JSON.stringify([...all.values()]));
  }
  console.log('DONE', all.size);
  await b.close();
})();
