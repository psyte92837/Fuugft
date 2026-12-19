const { chromium } = require('playwright'); const fs = require('fs');
const ROLES = [156,160,10,12,150,25,165,34,36,73,155,96,164,104,157,107,112,113,148,114,116,121,124,125,126];
(async () => {
  const b = await chromium.launch(); const ctx = await b.newContext({ locale: 'ru-RU' });
  await ctx.route('**/*', r => (['image','font','media','stylesheet'].includes(r.request().resourceType()) || !/^https:\/\/hh\.ru\//.test(r.request().url())) ? r.abort() : r.continue());
  const p = await ctx.newPage();
  const url = 'https://hh.ru/search/vacancy?work_format=REMOTE&area=113&' + ROLES.map(r => 'professional_role=' + r).join('&');
  await p.goto(url, { waitUntil: 'domcontentloaded', timeout: 60000 });
  const d = JSON.parse(await p.evaluate(() => document.querySelector('#HH-Lux-InitialState').innerHTML));
  const vs = d.vacancySearchResult;
  console.log('total', vs.totalResults, 'perPage', vs.vacancies.length, 'lastPage', vs.paging && vs.paging.lastPage && vs.paging.lastPage.page);
  const g = d.searchClusters.professional_role.groups;
  const rows = Object.values(g).filter(x => ROLES.includes(+x.id)).sort((a, b) => b.count - a.count);
  rows.forEach(x => console.log(x.id, x.count, x.title));
  console.log('sum', rows.reduce((s, x) => s + x.count, 0));
  const ex = d.searchClusters.experience.groups; console.log('exp', JSON.stringify(Object.values(ex).map(x => [x.id, x.count])));
  fs.writeFileSync('it/role_counts.json', JSON.stringify(rows));
  await b.close();
})();
