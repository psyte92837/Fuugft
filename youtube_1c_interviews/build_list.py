# Builds the video list (Markdown + CSV) from candidates.json gathered by yt_search.py.
import json, csv, sys, re, datetime as dt
src, out_md, out_csv = sys.argv[1:4]
C = json.load(open(src))
cut = dt.datetime(2019, 12, 13, tzinfo=dt.timezone.utc)
ROLE = [('Архитектор', r'архитект|architect'), ('Аналитик', r'аналитик|analyst'), ('Консультант / внедренец', r'консультант|внедрен'),
        ('Руководитель / тимлид', r'руководител|тимлид|team ?lead|\blead\b|рп\b|проектов'), ('Тестировщик / DevOps', r'тестиров|qa\b|devops'),
        ('Программист / разработчик', r'программист|разработчик|developer|прогер|кодер|junior|middle|senior|джун|мидл|сеньор|стаж')]
KIND = [('Разбор / советы о собеседованиях', r'как (успешно )?пройти|вопрос|ответ|ошибк|совет|подготов|чек-?лист|разбор|топ[\s-]?\d|что спрашивают|как не|почему'),
        ('Собеседование (реальное / мок)', r'.')]
def pick(t, rules, default): return next((n for n, p in rules if re.search(p, t, re.I)), default)
ONEC = re.compile(r'(?<![\w-])1\s?[сcСC](?![а-яёa-z])|одинэс|1с:|1c:', re.I)
rows = []
for c in C:
    if not ONEC.search(c['title']): continue
    if (c.get('duration') or 0) <= 1200: continue
    ts = c.get('timestamp') or c.get('release_timestamp')
    d = dt.datetime.fromtimestamp(ts, dt.timezone.utc) if ts else None
    if d and d < cut: continue
    rows.append(dict(id=c['id'], url=f"https://www.youtube.com/watch?v={c['id']}", title=c['title'], date=d.strftime('%Y-%m') if d else '',
                     duration_min=round(c['duration'] / 60), channel=c.get('channel') or '', views=c.get('view_count') or '',
                     role=pick(c['title'], ROLE, 'Программист (роль не указана)'), kind=pick(c['title'], KIND, 'Собеседование (реальное / мок)'), found_by='; '.join(c.get('sources', []))[:300]))
rows.sort(key=lambda r: r['date'], reverse=True)
rows = rows[:300]
with open(out_csv, 'w', newline='', encoding='utf-8') as f:
    w = csv.DictWriter(f, fieldnames=list(rows[0].keys()) + ['transcript']); w.writeheader(); [w.writerow(dict(r, transcript='')) for r in rows]
from collections import Counter
L = [f"# Собеседования 1С на YouTube: {len(rows)} видео длиннее 20 минут (с декабря 2019)", "",
     f"Собрано {dt.date.today():%d.%m.%Y}: поиск YouTube по 33 запросам и каналы, где нашлось 2+ подходящих видео. В выборке только видео, где в названии есть 1С и собеседование/интервью/interview/mock.", "",
     "**Расшифровок в этом файле нет.** YouTube отвечает облачному IP проверкой на бота (капча google.com/sorry), поэтому субтитры отсюда скачать нельзя. Чтобы добавить расшифровки, запустите `fetch_transcripts.py` на своём компьютере: он возьмёт `videos.csv` и соберёт один файл со всеми текстами.", "",
     "**Названия:** часть русских названий YouTube отдал облаку в автопереводе на английский (интерфейс по умолчанию англоязычный). Ссылки верные, а `fetch_transcripts.py` при запуске у вас заменит названия на оригинальные.", "",
     "**Дата** примерная, до месяца: она восстановлена из подписи в выдаче («2 года назад»), так как точная дата тоже приходит только от плеера. Поэтому видео на границе 7 лет могли попасть в список или выпасть с ошибкой примерно в год.", "",
     "**По роли:** " + ', '.join(f'{k} — {v}' for k, v in Counter(r['role'] for r in rows).most_common()) + ".", "",
     "**По типу:** " + ', '.join(f'{k} — {v}' for k, v in Counter(r['kind'] for r in rows).most_common()) + " (тип определён по словам в названии, грубо).", "",
     "| № | Дата (≈) | Мин | Роль | Тип | Название | Канал | Просмотры |", "|---:|---|---:|---|---|---|---|---:|"]
esc = lambda s: str(s).replace('|', '\\|')
for i, r in enumerate(rows, 1):
    L.append(f"| {i} | {r['date'] or '?'} | {r['duration_min']} | {r['role']} | {r['kind']} | [{esc(r['title'])}]({r['url']}) | {esc(r['channel'])} | {r['views']} |")
open(out_md, 'w').write('\n'.join(L) + '\n')
print(len(rows), Counter(r['role'] for r in rows), Counter(r['kind'] for r in rows))
