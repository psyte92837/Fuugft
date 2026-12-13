import json, re, sys, collections
V = json.load(open(sys.argv[1]))
N = len(V)
C = collections.Counter
def low(v): return (v['title']+' \n '+v['description']+' \n '+' '.join(v['skills'])).lower()

CATS = {
 "Конфигурации 1С": {
  "ERP (1С:ERP)": r"\berp\b|управление предприятием", "УТ (Управление торговлей)": r"\bут\b|ут ?11|управление торговлей",
  "КА (Комплексная автоматизация)": r"\bка ?2|комплексн\w* автоматизац", "БП (Бухгалтерия)": r"\bбп\b|бп ?3|бухгалтери\w* предприяти|1с:? ?бухгалтери",
  "ЗУП": r"\bзуп\b|зарплат\w* и управлени\w* персонал", "УНФ": r"\bунф\b|управление нашей фирмой",
  "Документооборот / ДО": r"документооборот|\b1с:?до\b", "Розница": r"розниц", "WMS / Склад": r"\bwms\b|управление складом",
  "БСП": r"\bбсп\b|библиотек\w* стандартных подсистем", "CRM": r"\bcrm\b", "УХ / Холдинг": r"\bух\b|управление холдингом",
  "УПП / производственный контур": r"\bупп\b|управление производственным|производственн\w* (учет|учёт|контур|модул|план)", "ТОИР / MES": r"тоир|\bmes\b",
 },
 "Технологии и навыки 1С": {
  "Управляемые формы": r"управляем\w* форм", "СКД": r"\bскд\b|система компоновки", "Язык запросов / оптимизация": r"язык\w* запрос|запрос\w* 1|оптимизац\w* запрос|написани\w* запрос|запрос",
  "Обмены данными (КД, EnterpriseData)": r"обмен|конвертаци\w* данных|\bкд ?[23]?\b|enterprisedata", "Расширения конфигурации": r"расширени",
  "Обновление конфигураций": r"обновлени\w* (типов|нетипов|конфигурац|релиз|баз)|обновлени\w* 1", "Регламентированный/упр. учёт": r"учет|учёт",
  "Интеграции (HTTP/REST/SOAP)": r"http|rest|soap|web-?сервис|веб-?сервис", "JSON/XML": r"json|xml",
  "Производительность (ЦУП, тех. журнал)": r"производительност|технологическ\w* журнал|цуп|\bкип\b|блокиров",
  "Хранилище конфигурации": r"хранилищ", "EDT": r"\bedt\b", "Git": r"\bgit", "Внешние компоненты/обработки": r"внешн\w* (обработ|компонент|отчет)",
  "Мобильная платформа 1С": r"мобильн", "Обычные формы": r"обычн\w* форм", "Тестирование (Vanessa/xUnit)": r"vanessa|xunit|yaxunit|\bвa\b|автотест",
 },
 "Внешний стек": {
  "MS SQL": r"ms ?sql|sql server|mssql", "PostgreSQL": r"postgre", "SQL (общее)": r"\bsql\b", "Linux": r"linux", "Python": r"python",
  "JavaScript": r"javascript|\bjs\b", "Jira": r"jira", "Confluence": r"confluence", "Битрикс/сайты": r"битрикс|bitrix",
  "Kafka/RabbitMQ (очереди)": r"kafka|rabbit", "Docker": r"docker", "ЭДО/ЕГАИС/Маркировка": r"\bэдо\b|егаис|маркировк|честный знак|меркурий",
  "BPMN/UML": r"bpmn|uml", "Power BI / BI": r"power ?bi|\bbi\b",
 },
 "Сертификации": {
  "1С:Специалист": r"1\s?[сc]\s?:?\s?специалист|специалист\w* по платформ|сертификат\w* специалист|специалист\w* 1\s?[сc]", "1С:Профессионал": r"1\s?[сc]\s?:?\s?профессионал|профессионал\w* по платформ|сертификат\w* профессионал", "1С:Эксперт": r"1\s?[сc]\s?:?\s?эксперт|эксперт\w* по технологическ", "Сертификаты (любые)": r"сертифик|аттестат",
 },
 "Задачи": {
  "Доработка типовых конфигураций": r"доработ", "Разработка нового функционала": r"разработк\w* (нов|функц)|новых", "Сопровождение/поддержка": r"сопровожд|поддержк",
  "Интеграции с внешними системами": r"интеграц", "Внедрение": r"внедрен", "Анализ требований/ТЗ": r"\bтз\b|техническ\w* задан|требовани\w* (заказчик|пользовател)|постановк",
  "Отчёты и печатные формы": r"отчет|отчёт|печатн", "Миграция/перенос данных": r"перенос|миграц|переход", "Консультирование пользователей": r"консульт",
  "Код-ревью/архитектура": r"ревью|review|архитект", "Наставничество/руководство": r"наставни|руковод|лид|lead|ментор",
 },
 "Условия": {
  "Удалёнка": r"удал[её]н", "Гибрид": r"гибрид", "ДМС": r"\bдмс\b|медицинск\w* страхов", "Оформление по ТК": r"\bтк\b|трудов\w* кодекс|официальн\w* трудоустр",
  "Обучение/сертификация за счёт компании": r"обучени|сертификац\w* за сч|оплат\w* (обучени|курс|сертиф)", "IT-аккредитация/льготы": r"аккредит",
  "Белая зарплата": r"бел\w* (зарплат|з/п)", "Премии/бонусы": r"преми|бонус|kpi",
 },
}
res = {}
for cat, d in CATS.items():
    res[cat] = sorted(((k, sum(1 for v in V if re.search(p, low(v)))) for k, p in d.items()), key=lambda x: -x[1])
skills = C(s.strip() for v in V for s in set(v['skills']) if s.strip())
exp = C(v['experience'] or '—' for v in V)
def sal(s):
    s = s.replace(' ','').replace('\xa0','').replace(' ','')
    nums = [int(x) for x in re.findall(r'\d{4,7}', s)]
    if not nums: return None
    gross = 'довычета' in s
    lo = nums[0] if 'от' in s else None; hi = None
    if 'до' in s.replace('довычета','') : hi = nums[-1] if lo is None or len(nums)>1 else None
    if lo is None and hi is None: lo = nums[0]
    m = (lo+hi)/2 if lo and hi else (lo or hi)
    if gross: m *= 0.87
    if not ('₽' in s or 'руб' in s): return None
    return m
sal_by_exp = collections.defaultdict(list)
for v in V:
    m = sal(v['salary'])
    if m: sal_by_exp[v['experience'] or '—'].append(m)
allsal = sorted(x for l in sal_by_exp.values() for x in l)
city = C((v['location'].split(',')[0].strip() or '—') for v in V)
fmt = C()
for v in V:
    t = (v['schedule']+' '+v['description']).lower()
    fmt['удалённо' if 'удал' in t else ('гибрид' if 'гибрид' in t else 'офис/не указано')] += 1
json.dump(dict(N=N, cats=res, skills=skills.most_common(40), exp=exp.most_common(), city=city.most_common(12), fmt=fmt.most_common(),
  salary=dict(n=len(allsal), median=allsal[len(allsal)//2] if allsal else 0, p25=allsal[len(allsal)//4] if allsal else 0, p75=allsal[3*len(allsal)//4] if allsal else 0,
  by_exp={k: (len(l), sorted(l)[len(l)//2]) for k, l in sal_by_exp.items()}),
  companies=C(v['company'] for v in V).most_common(10)), open(sys.argv[2],'w'), ensure_ascii=False, indent=1)
