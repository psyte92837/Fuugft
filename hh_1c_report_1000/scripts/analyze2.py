import json, re, sys, collections, statistics as stt, html
from datetime import datetime
C = collections.Counter
V = [json.loads(l) for l in open(sys.argv[1]) if l.strip()]
N = len(V)

def txt(v):
    k = ' '.join(s if isinstance(s, str) else s.get('name', '') for s in (v['vacancy'].get('keySkills') or []))
    return (v['vacancy']['name'] + '\n' + v['descText'] + '\n' + k).lower()
for v in V: v['_t'] = txt(v)

def net_month(v):
    c = v['vacancy'].get('compensation') or {}
    if not c or c.get('currencyCode') not in ('RUR', None): return None
    if c.get('mode') not in (None, 'MONTH'): return None
    f, t = c.get('perModeFrom') or c.get('from'), c.get('perModeTo') or c.get('to')
    if not f and not t: return None
    m = (f + t) / 2 if f and t else (f or t)
    if c.get('gross'): m *= 0.87
    return m if 15000 < m < 1500000 else None
for v in V: v['_sal'] = net_month(v)
import hashlib
for v in V: v['_clone'] = hashlib.md5(((v['vacancy'].get('company') or {}).get('visibleName','') + v['vacancy']['name'] + v['descText'][:2000]).encode()).hexdigest()
TODAY = max((v['scrapedAt'][:10]) for v in V)
def rpd(v):
    r = (v.get('extra') or {}).get('totalResponsesCount'); d = v['vacancy'].get('publicationTimeIso')
    if r is None or not d: return None
    days = max(1, (datetime.fromisoformat(v['scrapedAt'][:19]) - datetime.fromisoformat(d[:19])).days)
    return r / days
def med(xs): xs = [x for x in xs if x]; return round(stt.median(xs)) if xs else None
def q(xs, p): xs = sorted(x for x in xs if x); return round(xs[int(p * (len(xs) - 1))]) if xs else None

EXP = {'noExperience': 'Нет опыта', 'between1And3': '1–3 года', 'between3And6': '3–6 лет', 'moreThan6': '6+ лет'}
def exp(v): return EXP.get(v['vacancy'].get('workExperience'), '—')
def region(v):
    a = v['vacancy'].get('area') or {}
    n = a.get('name', '')
    if '.113.' not in (a.get('path') or '.113.'): return 'Другие страны'
    return 'Москва' if n == 'Москва' else 'Санкт-Петербург' if n == 'Санкт-Петербург' else 'Регионы РФ'
WF = {'REMOTE': 'Удалённо', 'HYBRID': 'Гибрид', 'ON_SITE': 'Офис', 'FIELD_WORK': 'Разъездной'}
def fmt(v):
    w = v['vacancy'].get('workFormats') or []
    return 'Удалённо' if 'REMOTE' in w else 'Гибрид' if 'HYBRID' in w else 'Офис' if w else 'Не указано'
def grade(v):
    n = v['vacancy']['name'].lower()
    if re.search(r'lead|лид|руководит|тимлид|архитект|head', n): return 'Lead / Архитектор / Руководитель'
    if re.search(r'senior|ведущ|старш|сеньор|главн', n): return 'Senior / Ведущий / Старший'
    if re.search(r'middle|мидл', n): return 'Middle'
    if re.search(r'junior|младш|стаж|начинающ|джун|intern|помощник|ученик', n): return 'Junior / Стажёр'
    return 'Без грейда в названии'
def resp(v): return (v.get('extra') or {}).get('totalResponsesCount')
def pubday(v): return (v['vacancy'].get('publicationTimeIso') or '')[:10]

CATS = json.load(open(sys.argv[3]))
def has(v, pat): return re.search(pat, v['_t']) is not None

out = {'N': N}
out['period'] = [min(pubday(v) for v in V), max(pubday(v) for v in V)]
out['by_day'] = sorted(C(pubday(v) for v in V).items())
out['by_week'] = sorted(C(datetime.fromisoformat(pubday(v)).strftime('%G-W%V') for v in V).items())
sal = [v['_sal'] for v in V if v['_sal']]
out['salary'] = dict(n=len(sal), share=round(100 * len(sal) / N), p10=q(sal, .1), p25=q(sal, .25), median=med(sal), p75=q(sal, .75), p90=q(sal, .9), mean=round(stt.mean(sal)))
comp = [v['vacancy'].get('compensation') or {} for v in V]
out['sal_kind'] = dict(fork=sum(1 for c in comp if c.get('from') and c.get('to')), only_from=sum(1 for c in comp if c.get('from') and not c.get('to')), only_to=sum(1 for c in comp if c.get('to') and not c.get('from')), gross=sum(1 for c in comp if c.get('gross') and (c.get('from') or c.get('to'))))
def group(fn, order=None):
    g = collections.defaultdict(list)
    for v in V: g[fn(v)].append(v)
    keys = order or sorted(g, key=lambda k: -len(g[k]))
    return [dict(k=k, n=len(g[k]), pct=round(100 * len(g[k]) / N), n_sal=sum(1 for v in g[k] if v['_sal']), median=med(v['_sal'] for v in g[k]), p25=q([v['_sal'] for v in g[k]], .25), p75=q([v['_sal'] for v in g[k]], .75), resp_median=med(resp(v) for v in g[k])) for k in keys if k in g]
out['by_exp'] = group(exp, ['Нет опыта', '1–3 года', '3–6 лет', '6+ лет'])
out['by_grade'] = group(grade, ['Junior / Стажёр', 'Middle', 'Без грейда в названии', 'Senior / Ведущий / Старший', 'Lead / Архитектор / Руководитель'])
out['by_region'] = group(region, ['Москва', 'Санкт-Петербург', 'Регионы РФ', 'Другие страны'])
out['by_format'] = group(fmt, ['Удалённо', 'Гибрид', 'Офис', 'Не указано'])
out['by_accr'] = group(lambda v: 'IT-аккредитация' if (v['vacancy'].get('company') or {}).get('accreditedITEmployer') else 'Без аккредитации')
out['cities'] = C((v['vacancy'].get('area') or {}).get('name', '—') for v in V).most_common(20)
out['employment'] = C(v['vacancy'].get('employmentForm') or '—' for v in V).most_common()
out['schedule'] = C(s for v in V for s in (v['vacancy'].get('workScheduleByDays') or [])).most_common()
out['hours'] = C(s for v in V for s in (v['vacancy'].get('workingHours') or [])).most_common()
out['contracts'] = dict(labor=sum(1 for v in V if v['vacancy'].get('acceptLaborContract')), civil=C(s for v in V for s in (v['vacancy'].get('civilLawContracts') or [])).most_common(), internship=sum(1 for v in V if v['vacancy'].get('internship')))
PERSON = re.compile(r'^(ип\s+)?[А-ЯЁ][а-яё]+\s+[А-ЯЁ][а-яё]+\s+[А-ЯЁ][а-яё]+(вич|вна|ична|оглы|кызы)$', re.I)
emp = C(html.unescape((v['vacancy'].get('company') or {}).get('visibleName', '—')) for v in V)
out['employers'] = [(k, n) for k, n in emp.most_common(40) if not PERSON.match(k.strip())][:25]
out['countries'] = C(region(v) == 'Другие страны' for v in V)[True]
out['n_employers'] = len(set((v['vacancy'].get('company') or {}).get('id') for v in V))
out['accredited'] = sum(1 for v in V if (v['vacancy'].get('company') or {}).get('accreditedITEmployer'))
r = [resp(v) for v in V if resp(v) is not None]
out['responses'] = dict(n=len(r), median=med(r), p25=q(r, .25), p75=q(r, .75), p90=q(r, .9))
def norm(s): return re.sub(r'\s+', ' ', s.replace('1C', '1С').replace('1c', '1С').replace(':', ': ').replace(' :', ':')).strip()
ks = C(norm(s if isinstance(s, str) else s.get('name', '')) for v in V for s in set((x if isinstance(x, str) else x.get('name', '')) for x in (v['vacancy'].get('keySkills') or [])))
out['keyskills'] = ks.most_common(60)
out['keyskills_share'] = round(100 * sum(1 for v in V if v['vacancy'].get('keySkills')) / N)
out['roles'] = C(r for v in V for r in (v['vacancy'].get('professionalRoleIds') or [])).most_common(8)
out['languages'] = C((l.get('name') if isinstance(l, dict) else str(l)) for v in V for l in (v['vacancy'].get('languages') or [])).most_common(5)
cats = {}
base = med(sal)
for cat, d in CATS.items():
    rows = []
    for k, pat in d.items():
        w = [v for v in V if has(v, pat)]; wo = [v for v in V if not has(v, pat)]
        mw, mwo = med(v['_sal'] for v in w), med(v['_sal'] for v in wo)
        nws = sum(1 for v in w if v['_sal'])
        w36 = [v['_sal'] for v in w if exp(v) == '3–6 лет' and v['_sal']]; wo36 = [v['_sal'] for v in wo if exp(v) == '3–6 лет' and v['_sal']]
        p36 = round(100 * (med(w36) / med(wo36) - 1)) if len(w36) >= 12 and len(wo36) >= 12 else None
        rows.append(dict(k=k, premium_36=p36, n_sal_36=len(w36), n=len(w), pct=round(100 * len(w) / N), n_sal=nws, med_with=mw, med_without=mwo, premium=(round(100 * (mw / mwo - 1)) if mw and mwo and nws >= 15 else None),
                         by_exp={e: round(100 * sum(1 for v in w if exp(v) == e) / max(1, sum(1 for v in V if exp(v) == e))) for e in EXP.values()}))
    cats[cat] = sorted(rows, key=lambda x: -x['n'])
out['cats'] = cats
# co-occurrence of configurations
conf = CATS['Конфигурации 1С']
pairs = C()
for v in V:
    hs = sorted(k for k, p in conf.items() if has(v, p))
    for i in range(len(hs)):
        for j in range(i + 1, len(hs)): pairs[(hs[i], hs[j])] += 1
out['conf_pairs'] = [(a + ' + ' + b, n) for (a, b), n in pairs.most_common(12)]
cl = C(v['_clone'] for v in V)
out['clones'] = dict(unique_texts=len(cl), in_clone_groups=sum(n for n in cl.values() if n > 1), groups=sum(1 for n in cl.values() if n > 1), max_group=max(cl.values()))
rp = [rpd(v) for v in V if rpd(v) is not None]
out['resp_per_day'] = dict(median=round(med(rp) or 0, 1) if rp else None)
for key, fn in [('rpd_by_exp', exp), ('rpd_by_format', fmt), ('rpd_by_region', region)]:
    g = collections.defaultdict(list)
    for v in V:
        x = rpd(v)
        if x is not None: g[fn(v)].append(x)
    out[key] = {k: round(stt.median(x), 1) for k, x in g.items()}
# salary vs responses: does posting salary attract more responses?
out['resp_with_salary'] = dict(with_sal=med(resp(v) for v in V if v['_sal']), without=med(resp(v) for v in V if not v['_sal']))
# salary by grade x region matrix
mat = collections.defaultdict(list)
for v in V:
    if v['_sal']: mat[(exp(v), region(v))].append(v['_sal'])
out['sal_exp_region'] = [[e, r, len(mat[(e, r)]), med(mat[(e, r)])] for e in EXP.values() for r in ['Москва', 'Санкт-Петербург', 'Регионы РФ'] if mat[(e, r)]]
out['desc_len_median'] = med(len(v['descText']) for v in V)
json.dump(out, open(sys.argv[2], 'w'), ensure_ascii=False, indent=1)
print('ok', N, out['period'], out['salary'])

# ---- flat rows for the dashboard: one row per (section, item) ----
rows = []
def add(section, item, **kw):
    r = dict(section=section, item=item, n=None, pct=None, n_sal=None, median=None, p25=None, p75=None, premium_36=None, resp_median=None, order=len(rows))
    r.update(kw); rows.append(r)
add('Итого', 'Вакансий', n=N)
add('Итого', 'Работодателей', n=out['n_employers'])
add('Итого', 'Зарплата указана', n=out['salary']['n'], pct=out['salary']['share'])
add('Итого', 'Зарплата, все', n=out['salary']['n'], median=out['salary']['median'], p25=out['salary']['p25'], p75=out['salary']['p75'])
add('Итого', 'Отклики на вакансию', n=out['responses']['n'], median=out['responses']['median'], p25=out['responses']['p25'], p75=out['responses']['p75'])
add('Итого', 'Отклики в день', median=out['resp_per_day']['median'])
add('Итого', 'Ключевые навыки заполнены', pct=out['keyskills_share'])
add('Итого', 'IT-аккредитация', n=out['accredited'], pct=round(100 * out['accredited'] / N))
add('Итого', 'Вакансии вне России', n=out['countries'], pct=round(100 * out['countries'] / N))
add('Итого', 'Дубли по городам', n=out['clones']['in_clone_groups'], pct=round(100 * out['clones']['in_clone_groups'] / N))
for sec, key in [('Опыт', 'by_exp'), ('Грейд', 'by_grade'), ('Регион', 'by_region'), ('Формат', 'by_format'), ('Аккредитация', 'by_accr')]:
    for g in out[key]:
        add(sec, g['k'], n=g['n'], pct=g['pct'], n_sal=g['n_sal'], median=g['median'], p25=g['p25'], p75=g['p75'], resp_median=g['resp_median'])
for e, r_, n_, m in out['sal_exp_region']:
    add('Зарплата: опыт × регион', f'{e} · {r_}', n_sal=n_, median=m)
for cat, rs in out['cats'].items():
    for r in rs:
        add(cat, r['k'], n=r['n'], pct=r['pct'], n_sal=r['n_sal'], median=r['med_with'], premium_36=r['premium_36'])
for k, n in out['keyskills'][:30]:
    add('Ключевые навыки (поле hh.ru)', k, n=n, pct=round(100 * n / N))
for k, n in out['cities'][:15]:
    add('Города', k, n=n, pct=round(100 * n / N))
for k, n in out['employers'][:15]:
    add('Работодатели', k, n=n, pct=round(100 * n / N))
LBL = {'FULL': 'Полная', 'PART': 'Частичная', 'PROJECT': 'Проектная', 'FLY_IN_FLY_OUT': 'Вахта', 'SIDE_JOB': 'Подработка'}
for k, n in out['employment']:
    add('Занятость', LBL.get(k, k), n=n, pct=round(100 * n / N))
CL = {'SELF_EMPLOYED': 'Самозанятость', 'INDIVIDUAL_ENTREPRENEUR': 'ИП', 'INDIVIDUAL_PERSON': 'ГПХ с физлицом'}
add('Договор', 'Трудовой договор', n=out['contracts']['labor'], pct=round(100 * out['contracts']['labor'] / N))
for k, n in out['contracts']['civil']:
    add('Договор', CL.get(k, k), n=n, pct=round(100 * n / N))
for k, n in out['conf_pairs'][:10]:
    add('Связки конфигураций', k, n=n, pct=round(100 * n / N))
for d, n in out['by_week']:
    add('Публикации по неделям', d, n=n, pct=round(100 * n / N))
meta = [dict(label='analyze2.py', value=open(__file__).read(), type='code', lang='python'),
        dict(label='cats.json (шаблоны поиска по тексту)', value=open(sys.argv[3]).read(), type='code', lang='json'),
        dict(label='Input', value=f'{N} вакансий hh.ru, опубликованы {out["period"][0]} — {out["period"][1]}, собраны {TODAY}')]
json.dump(dict(rows=rows, meta=meta), open(sys.argv[2].replace('.json', '_rows.json'), 'w'), ensure_ascii=False)
