import json, re, sys, statistics as st, collections, math, csv, datetime as dt
V = json.load(open(sys.argv[1])); OUTDIR = sys.argv[2]
ROLE = {int(r['id']): r['title'] for r in json.load(open(sys.argv[3]))}
NOW = dt.datetime.fromisoformat(sys.argv[4]) if len(sys.argv) > 4 else dt.datetime.now(dt.timezone.utc)
EXP = {'noExperience': 'Без опыта', 'between1And3': '1–3 года', 'between3And6': '3–6 лет', 'moreThan6': '6+ лет'}
def med(x): x = [i for i in x if i is not None]; return st.median(x) if x else None
for v in V:
    rs = [int(r) for r in v['roles']] or [int(v['roleQuery'])]
    v['role'] = ROLE.get(int(v['roleQuery']), '') if int(v['roleQuery']) in rs else ROLE.get(rs[0], str(rs[0]))
    pub = dt.datetime.fromisoformat(v['published']) if v['published'] else None
    v['age_days'] = max(1.0, (NOW - pub).total_seconds() / 86400) if pub else None
    v['rpd'] = v['responses'] / v['age_days'] if v['responses'] is not None and v['age_days'] else None
    sal = None
    if v['currency'] == 'RUR' and (v['mode'] in (None, 'MONTH')) and (v['from'] or v['to']):
        f, t = v['from'], v['to']; m = (f + t) / 2 if f and t else (f or t); sal = m * (0.87 if v['gross'] else 1)
        if not 10000 < sal < 2000000: sal = None
    v['salary'] = sal
    v['easy_apply'] = (not v['letterRequired']) and (not v['hasTest'])
GRADE = r'\b(junior\+?|middle\+?|senior|lead|team ?lead|тимлид|ведущий|ведущая|старший|старшая|младший|младшая|главный|главная|стажер|стажёр|intern|trainee|head of|principal|staff|джуниор|мидл|сеньор|начинающий|помощник)\b'
def norm(t):
    t = t.lower().replace('ё', 'е')
    t = re.sub(r'\(.*?\)|\[.*?\]|«|»|"', ' ', t)
    t = re.sub(r'\s[/|–—-]\s.*$', ' ', t)          # cut "Title / extra" tails
    t = re.sub(GRADE, ' ', t)
    t = re.sub(r'[,.:;!]+.*$', ' ', t)             # cut after comma
    t = re.sub(r'\s+', ' ', t).strip(' -/')
    return t
SYN = {'программист': 'разработчик', 'developer': 'разработчик', 'разработчица': 'разработчик', 'engineer': 'инженер', 'инженера': 'инженер',
       'специалиста': 'специалист', 'specialist': 'специалист', 'аналитика': 'аналитик', 'analyst': 'аналитик', 'manager': 'менеджер',
       'тестировщик': 'qa', 'тестирования': 'qa', 'tester': 'qa', 'golang': 'go', 'js': 'javascript', 'c': '1с', 'с': '1с', '1c': '1с'}
STOP = {'в', 'на', 'по', 'для', 'и', 'с', 'of', 'the', 'and', 'in', 'удаленно', 'удаленная', 'удаленный', 'удаленка', 'remote', 'работа', 'вакансия', 'команду', 'компанию', 'отдел'}
def key(t):
    t = re.sub(r'[/+]', ' ', t.replace('-', ' '))
    toks = [SYN.get(w, w) for w in re.findall(r'[a-zа-я0-9#.+]+', t) if w not in STOP]
    return ' '.join(sorted(set(toks)))
for v in V:
    v['norm'] = norm(v['name']) or v['name'].lower()
    v['key'] = key(v['norm']) or v['norm']
labels = collections.defaultdict(collections.Counter)
for v in V: labels[v['key']][v['norm']] += 1
for v in V: v['title_group'] = labels[v['key']].most_common(1)[0][0]
TECH = [('1С', r'1\s?[сc]\b|1с|1c'), ('Python', r'python|питон'), ('Java', r'\bjava\b'), ('Kotlin', r'kotlin'), ('Go', r'\bgo\b|golang'),
        ('PHP', r'\bphp'), ('JavaScript/TypeScript', r'javascript|typescript|\bjs\b|\bts\b|node'), ('Frontend', r'front|фронт|react|vue|angular'),
        ('C#/.NET', r'c#|\.net|дотнет'), ('C/C++', r'c\+\+|(?<![0-9])\bc\b(?![#+])'), ('iOS/Swift', r'\bios\b|swift'), ('Android', r'android'),
        ('Flutter', r'flutter'), ('Data/ML', r'\bml\b|machine learning|data scien|llm|\bai\b|нейросет|computer vision'),
        ('SQL/DWH', r'sql|dwh|etl|data engineer'), ('QA', r'\bqa\b|тестиров|aqa|автотест'), ('DevOps/SRE', r'devops|sre|kubernetes'),
        ('Bitrix', r'битрикс|bitrix'), ('Rust', r'\brust\b'), ('Ruby', r'ruby'), ('Unity/GameDev', r'unity|unreal|game|игр'),
        ('Битрикс24/CRM', r'crm|amocrm|битрикс ?24'), ('Поддержка', r'поддержк|support|helpdesk|хелпдеск'), ('UX/UI', r'ux|ui|дизайн')]
for v in V: v['tech'] = [k for k, p in TECH if re.search(p, v['name'].lower())]
NOISE = re.compile(r'менеджер по продажам|агент по продажам|помощник руководителя|ассистент руководителя|координатор|недвижимост|консультант по выбору|продаж|риелтор|оператор call|колл-центр|call-центр|администратор школы|менеджер по работе с клиентами|интерьер', re.I)
for v in V: v['noise'] = bool(NOISE.search(v['name']))
ALL = V
seen = set(); DEDUP = []
for v in sorted(V, key=lambda v: v['published'] or ''):
    if v['noise']: continue
    k = (v['company'], v['key'])
    if k in seen: continue
    seen.add(k); DEDUP.append(v)
copies = collections.Counter((v['company'], v['key']) for v in V if not v['noise'])
for v in V: v['copies'] = copies.get((v['company'], v['key']), 0)
V = DEDUP
N = len(V)
def summary(group):
    xs = group
    nvac = sum(v['copies'] for v in xs)
    return dict(n=len(xs), n_vac=nvac, share=round(100 * len(xs) / N, 1),
                resp_med=med(v['responses'] for v in xs), rpd_med=round(med(v['rpd'] for v in xs) or 0, 1),
                junior_share=round(100 * sum(1 for v in xs if v['experience'] in ('noExperience', 'between1And3')) / len(xs)),
                noexp_share=round(100 * sum(1 for v in xs if v['experience'] == 'noExperience') / len(xs)),
                easy_share=round(100 * sum(1 for v in xs if v['easy_apply']) / len(xs)),
                sal_n=sum(1 for v in xs if v['salary']), sal_med=med(v['salary'] for v in xs),
                fresh_share=round(100 * sum(1 for v in xs if v['age_days'] and v['age_days'] <= 7) / len(xs)))
def ease_scores(rows, min_n):
    rows = [r for r in rows if r['n'] >= min_n]
    if not rows: return rows
    def z(vals):
        m = st.mean(vals); s = st.pstdev(vals) or 1; return [(x - m) / s for x in vals]
    zc = z([-math.log1p(r['rpd_med']) for r in rows])      # less competition -> better
    zd = z([math.log1p(r['n']) for r in rows])             # more openings -> better
    zj = z([r['junior_share'] for r in rows])              # lower entry bar -> better
    ze = z([r['easy_share'] for r in rows])                # easy apply -> better
    for r, a, b, c, d in zip(rows, zc, zd, zj, ze):
        r['ease'] = round(0.45 * a + 0.25 * b + 0.2 * c + 0.1 * d, 2)
    rows.sort(key=lambda r: -r['ease'])
    for i, r in enumerate(rows, 1): r['rank'] = i
    return rows
by = lambda key: {k: [v for v in V if key(v) == k] for k in set(key(v) for v in V)}
roles = ease_scores([dict(k=k, **summary(g)) for k, g in by(lambda v: v['role']).items()], 10)
titles = ease_scores([dict(k=k, role=collections.Counter(v['role'] for v in g).most_common(1)[0][0], **summary(g)) for k, g in by(lambda v: v['title_group']).items()], 8)
tech = ease_scores([dict(k=k, **summary([v for v in V if k in v['tech']])) for k, _ in TECH if any(k in v['tech'] for v in V)], 15)
exp = [dict(k=EXP.get(k, k), **summary(g)) for k, g in sorted(by(lambda v: v['experience']).items(), key=lambda x: list(EXP).index(x[0]) if x[0] in EXP else 9)]
role_exp = []
for r in roles:
    for e, el in EXP.items():
        g = [v for v in V if v['role'] == r['k'] and v['experience'] == e]
        if len(g) >= 8: role_exp.append(dict(k=f"{r['k']} · {el}", role=r['k'], exp=el, **summary(g)))
role_exp_rank = ease_scores(role_exp, 8)
out = dict(N=N, N_all=len(ALL), N_noise=sum(1 for v in ALL if v['noise']), N_clean_vac=sum(1 for v in ALL if not v['noise']), now=NOW.isoformat(), overall=summary(V), roles=roles, titles=titles, tech=tech, exp=exp, role_exp=role_exp_rank,
           acc=summary([v for v in V if v['accredited']]), top_companies=collections.Counter(v['company'] for v in V).most_common(20),
           fresh_rpd=med(v['rpd'] for v in V if v['age_days'] and v['age_days'] <= 3))
mass = collections.defaultdict(list)
for v in ALL:
    if not v['noise']: mass[(v['company'], v['key'])].append(v)
out['mass'] = sorted([dict(company=c, title=collections.Counter(x['name'] for x in g).most_common(1)[0][0], role=g[0]['role'], copies=len(g),
                     resp_med=med(x['responses'] for x in g), rpd_med=round(med(x['rpd'] for x in g) or 0, 1),
                     exp=collections.Counter(EXP.get(x['experience'], '') for x in g).most_common(1)[0][0], sal_med=med(x['salary'] for x in g),
                     cities=len(set(x['area'] for x in g))) for (c, k), g in mass.items() if len(g) >= 8], key=lambda r: -r['copies'])
raw_exp = {}
for e, el in EXP.items():
    g = [v for v in ALL if v['experience'] == e and not v['noise']]
    raw_exp[el] = dict(n=len(g), resp_med=med(x['responses'] for x in g), rpd_med=round(med(x['rpd'] for x in g) or 0, 1))
out['raw_exp'] = raw_exp
json.dump(out, open(f'{OUTDIR}/it_stats.json', 'w'), ensure_ascii=False, indent=1, default=float)
cols = ['id', 'url', 'name', 'title_group', 'not_it_flag', 'copies_same_employer', 'role', 'company', 'area', 'experience', 'salary_net', 'responses', 'age_days', 'responses_per_day', 'easy_apply', 'letter_required', 'has_test', 'accredited', 'published', 'tech']
with open(f'{OUTDIR}/remote_it_vacancies.csv', 'w', newline='', encoding='utf-8') as f:
    w = csv.writer(f); w.writerow(cols)
    for v in sorted(ALL, key=lambda v: (v['role'], v['rpd'] if v['rpd'] is not None else 1e9)):
        w.writerow([v['id'], f"https://hh.ru/vacancy/{v['id']}", v['name'], v['title_group'], v['noise'], v['copies'], v['role'], v['company'], v['area'], EXP.get(v['experience'], v['experience']),
                    round(v['salary']) if v['salary'] else '', v['responses'], round(v['age_days'], 1) if v['age_days'] else '', round(v['rpd'], 1) if v['rpd'] is not None else '',
                    v['easy_apply'], v['letterRequired'], v['hasTest'], v['accredited'], (v['published'] or '')[:10], '; '.join(v['tech'])])
print('ok', N, out['overall'])
