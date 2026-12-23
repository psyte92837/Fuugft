package ru.fuugft.hhauto.core

import kotlinx.serialization.Serializable

/** Пост Threads, найденный по поисковому запросу. */
@Serializable
data class ThreadsPost(
    val id: String,
    val user: String,
    val url: String,
    val text: String,
    /** Время публикации, секунды; 0 — неизвестно. */
    val postedAt: Long = 0,
    val query: String = "",
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
)

@Serializable
data class ThreadsSettings(
    /** Поисковые запросы через запятую или с новой строки. */
    val queries: String = "вакансия 1С, ищем программиста 1С, требуется разработчик 1С",
    /** Сначала свежие (вкладка «Последние» в поиске Threads). */
    val recent: Boolean = true,
    /** Слова в тексте поста: хотя бы одно (пусто — все). */
    val include: String = "",
    val exclude: String = "",
    /** Не старше, дней (0 — без ограничения). */
    val maxAgeDays: Int = 7,
    /** Сколько раз прокрутить выдачу на запрос (больше — больше постов). */
    val scrolls: Int = 4,
    val keepDays: Int = 60,
    val scheduleOn: Boolean = false,
    val intervalHours: Int = 3,
    val dailyMinute: Int = 540,
    val notifyNew: Boolean = true,
)

@Serializable
data class ThreadsRun(val at: Long, val tookSec: Int, val scheduled: Boolean, val queries: Int, val seen: Int, val matched: Int, val added: Int, val problem: String = "")

@Serializable
data class ThreadsData(
    val settings: ThreadsSettings = ThreadsSettings(),
    val posts: List<ThreadsPost> = emptyList(),
    val runs: List<ThreadsRun> = emptyList(),
    /** Убранные вручную: не показывать снова. */
    val hidden: Set<String> = emptySet(),
)

object ThreadsLogic {
    fun queries(s: ThreadsSettings): List<String> = s.queries.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun searchUrl(q: String, recent: Boolean): String =
        "https://www.threads.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8") + "&serp_type=default" + if (recent) "&filter=recent" else ""

    private val junk = Regex("^(\\d+([.,]\\d+)?\\s*(K|M|тыс\\.?|млн)?|\\d+\\s*(с|мин|ч|д|нед|s|m|h|d|w)|Translate|Перевести|Ещё|More|Like|Reply|Repost|Share|Нравится|Ответить|Поделиться|Автор|Author|Verified|·)$", RegexOption.IGNORE_CASE)

    /** Убрать из текста поста служебные строки (имя автора, время, счётчики, кнопки). */
    fun cleanText(raw: String, user: String): String = raw.lines().map { it.trim() }
        .map { l -> if (l.startsWith(user, true) && l.length - user.length <= 12 && l.length > user.length) l.substring(user.length).trim() else l }
        .filter { it.isNotEmpty() && !it.equals(user, true) && !it.equals("@$user", true) && !junk.matches(it) }
        .joinToString("\n").trim()

    fun matches(p: ThreadsPost, s: ThreadsSettings, now: Long): Boolean {
        if (s.maxAgeDays > 0 && p.postedAt > 0 && now - p.postedAt > s.maxAgeDays * 86_400L) return false
        val t = TitleFilter.norm(p.text)
        if (TitleFilter.words(s.exclude).any { t.contains(it) }) return false
        val inc = TitleFilter.words(s.include)
        return inc.isEmpty() || inc.any { t.contains(it) }
    }

    /** Добавить найденные посты; возвращает новые данные и число новых. */
    fun merge(d: ThreadsData, found: List<ThreadsPost>, now: Long): Pair<ThreadsData, Int> {
        val byId = d.posts.associateBy { it.id }.toMutableMap()
        var added = 0
        for (p in found) {
            if (p.id in d.hidden) continue
            val old = byId[p.id]
            if (old == null) { byId[p.id] = p.copy(firstSeen = now, lastSeen = now); added++ }
            else byId[p.id] = old.copy(lastSeen = now, text = p.text.ifBlank { old.text }, postedAt = if (p.postedAt > 0) p.postedAt else old.postedAt)
        }
        val keep = d.settings.keepDays.coerceAtLeast(1) * 86_400L
        val posts = byId.values.filter { now - it.lastSeen <= keep }.sortedByDescending { if (it.postedAt > 0) it.postedAt else it.firstSeen }
        return d.copy(posts = posts) to added
    }

    fun csv(posts: List<ThreadsPost>): String {
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        val f = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.US)
        return "\uFEFF" + "Дата;Автор;Запрос;Текст;Ссылка\n" + posts.joinToString("\n") {
            listOf(if (it.postedAt > 0) f.format(java.util.Date(it.postedAt * 1000)) else "", "@" + it.user, it.query, it.text, it.url).joinToString(";") { c -> q(c) }
        }
    }

    fun html(posts: List<ThreadsPost>, title: String): String {
        fun e(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val f = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.US)
        val cards = posts.joinToString("\n") { p ->
            """<div class="c"><div class="h"><a href="${e(p.url)}">@${e(p.user)}</a> · ${if (p.postedAt > 0) f.format(java.util.Date(p.postedAt * 1000)) else ""} · <span class="q">${e(p.query)}</span></div><div class="t">${e(p.text).replace("\n", "<br>")}</div></div>"""
        }
        return """<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${e(title)}</title>
<style>body{font-family:system-ui,sans-serif;margin:16px;background:#f6f7f9;color:#1d2330}h1{font-size:20px}.c{background:#fff;border-radius:10px;padding:12px 14px;margin:10px 0;box-shadow:0 1px 3px #0001}.h{font-size:13px;color:#667}.h a{color:#1b5fd1;font-weight:600;text-decoration:none}.q{background:#eef2fb;border-radius:6px;padding:1px 6px}.t{margin-top:6px;white-space:normal;line-height:1.4}</style></head>
<body><h1>${e(title)}</h1><p>Постов: ${posts.size}</p>$cards</body></html>"""
    }
}
