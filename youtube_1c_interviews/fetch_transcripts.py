"""Запуск на своём компьютере (домашний IP), Python 3.9+:
    pip install -U yt-dlp
    python fetch_transcripts.py videos.csv
Скачивает русские субтитры (авторские, иначе автоматические) для каждого видео из videos.csv,
уточняет дату публикации и собирает ВСЁ в один файл interviews_1c_full.md (+ interviews_1c_full.csv).
Можно прерывать и перезапускать: уже скачанное не качается заново (папка subs/)."""
import csv, json, os, sys, time, random, glob
import yt_dlp
src = sys.argv[1] if len(sys.argv) > 1 else 'videos.csv'
rows = list(csv.DictReader(open(src, encoding='utf-8')))
os.makedirs('subs', exist_ok=True)
opts = {'skip_download': True, 'writesubtitles': True, 'writeautomaticsub': True, 'subtitleslangs': ['ru', 'ru-orig'],
        'subtitlesformat': 'json3', 'outtmpl': 'subs/%(id)s.%(ext)s', 'quiet': True, 'ignoreerrors': True, 'extractor_args': {'youtube': {'lang': ['ru']}}}
def text_of(path):
    ev = json.load(open(path, encoding='utf-8')).get('events', [])
    out, last = [], -60000
    for e in ev:
        t = ''.join(s.get('utf8', '') for s in e.get('segs', []) or []).replace('\n', ' ').strip()
        if not t: continue
        ms = e.get('tStartMs', 0)
        if ms - last >= 60000:  # timestamp every minute
            out.append(f"\n[{ms // 60000:02d}:{ms // 1000 % 60:02d}] "); last = ms
        out.append(t + ' ')
    return ''.join(out).strip()
with yt_dlp.YoutubeDL(opts) as y:
    for i, r in enumerate(rows, 1):
        meta_path = f"subs/{r['id']}.meta.json"
        if not os.path.exists(meta_path):
            info = y.extract_info(r['url'], download=True)
            json.dump({'upload_date': (info or {}).get('upload_date'), 'title': (info or {}).get('title'), 'ok': bool(info)}, open(meta_path, 'w'), ensure_ascii=False)
            time.sleep(random.uniform(3, 7))
        m = json.load(open(meta_path))
        if m.get('upload_date'): r['date'] = f"{m['upload_date'][:4]}-{m['upload_date'][4:6]}-{m['upload_date'][6:]}"
        if m.get('title'): r['title'] = m['title']
        subs = sorted(glob.glob(f"subs/{r['id']}.ru*.json3"))
        r['transcript'] = text_of(subs[0]) if subs else ''
        print(f"{i}/{len(rows)} {'OK ' if r['transcript'] else 'нет субтитров'} {r['title'][:60]}", flush=True)
with open('interviews_1c_full.md', 'w', encoding='utf-8') as f:
    f.write(f"# Собеседования 1С на YouTube — {len(rows)} видео с расшифровками\n\n")
    for i, r in enumerate(rows, 1):
        f.write(f"\n---\n\n## {i}. {r['title']}\n\n- Ссылка: {r['url']}\n- Дата публикации: {r['date']}\n- Длительность: {r['duration_min']} мин\n- Канал: {r['channel']}\n- Роль: {r['role']}\n\n")
        f.write((r['transcript'] or '_Субтитров нет._') + '\n')
with open('interviews_1c_full.csv', 'w', newline='', encoding='utf-8') as f:
    w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
print('Готово: interviews_1c_full.md, interviews_1c_full.csv')
