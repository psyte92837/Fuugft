package ru.fuugft.hhauto.core

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Специализация (раздел сферы) и её профессии из справочника hh.ru. */
@Serializable
data class Role(val id: String, val name: String)

@Serializable
data class Specialization(val id: String, val name: String, val roles: List<Role>)

val EXPERIENCE = linkedMapOf(
    "noExperience" to "без опыта", "between1And3" to "1–3 года", "between3And6" to "3–6 лет", "moreThan6" to "6+ лет",
)
val WORK_FORMATS = linkedMapOf(
    "REMOTE" to "удалённо", "HYBRID" to "гибрид", "ON_SITE" to "в офисе", "FIELD_WORK" to "разъездной",
)

/** Что делать с дублями: одна и та же вакансия компании в разных городах. */
@Serializable
enum class DupMode(val ru: String) { KEEP_ONE("показывать один раз"), IGNORE_COMPANY("компанию в игнор"), OFF("показывать все") }

/** Дубли: та же компания + то же название (без города в скобках и без названия региона). */
object Dups {
    private val brackets = Regex("\\([^)]*\\)|\\[[^]]*]")
    private val junk = Regex("[^\\p{L}\\p{N}+#]+")
    fun title(name: String, area: String = ""): String {
        var t = name.lowercase().replace('ё', 'е').replace(brackets, " ")
        if (area.isNotBlank()) t = t.replace(area.lowercase().replace('ё', 'е'), " ")
        return t.replace(junk, " ").trim().split(' ').filter { it.isNotEmpty() && it != "г" && it != "город" }.joinToString(" ")
    }
    fun key(v: Vacancy): String? {
        val c = v.companyId ?: v.company.lowercase().trim().ifBlank { null } ?: return null
        val t = title(v.name, v.area).ifBlank { return null }
        return "$c|$t"
    }
}

/** Как читать выдачу hh.ru. */
@Serializable
enum class ReadVia(val ru: String) { BROWSER("встроенный браузер"), HTTP("HTTP, при неудаче — браузер") }

/** Настройки сканера. По умолчанию: айти, удалённо, Россия, 10 дней, менее 400 откликов, с зарплатой и без. */
@Serializable
data class ScanSettings(
    val specId: String = "11",
    /** Профессии внутри специализации; пусто — все. */
    val roleIds: Set<String> = emptySet(),
    val text: String = "",
    /** Регион hh.ru; пусто — все страны. */
    val area: String = "113",
    val formats: Set<String> = setOf("REMOTE"),
    val experience: Set<String> = emptySet(),
    val days: Int = 10,
    /** Оставлять вакансии, где откликов меньше этого числа; 0 — без ограничения. */
    val maxResponses: Int = 400,
    val onlyWithSalary: Boolean = false,
    /** Минимальная зарплата, ₽; 0 — не важно. Вакансии без зарплаты и в другой валюте не отсекает. */
    val minSalary: Long = 0,
    val titleInclude: String = "",
    val titleExclude: String = "",
    val skipTests: Boolean = false,
    val skipLetterRequired: Boolean = false,
    val dupMode: DupMode = DupMode.KEEP_ONE,
    /** По умолчанию браузер: на части телефонов/сетей hh.ru отвечает обычному HTTP предупреждением о VPN или соединение виснет (лог 22.12). */
    val readVia: ReadVia = ReadVia.BROWSER,
    /** Слова «в названии есть» передавать в поиск hh.ru (по названию): меньше лишних страниц. Работает, если «слова в поиске» пусты. */
    val titleToSearch: Boolean = true,
    /** Сканировать, пока не наберётся столько подходящих (прошедших фильтры) вакансий; 0 — все. */
    val maxFound: Int = 400,
    /** Порция для «Следующие N в отклики». */
    val sendBatch: Int = 50,
    /** Предел запросов к hh.ru за одно сканирование. */
    val maxPages: Int = 150,
    /** Сколько дней хранить вакансию после того, как она последний раз встретилась. */
    val keepDays: Int = 30,
    val scheduleOn: Boolean = false,
    /** Интервал в часах; 24 — раз в день в dailyMinute. */
    val intervalHours: Int = 24,
    /** Время ежедневного запуска, минут от полуночи. */
    val dailyMinute: Int = 9 * 60,
    val notifyNew: Boolean = true,
)

@Serializable
data class IgnoredCompany(val id: String?, val name: String)

@Serializable
data class ScanItem(
    val vacancy: Vacancy,
    val spec: String,
    val firstSeen: Long,
    val lastSeen: Long,
    /** Отправлена в список откликов (вкладка «Поиск»). */
    val sentAt: Long = 0,
)

/** Запись журнала сканера. */
@Serializable
data class ScanRun(
    val at: Long,
    val tookSec: Long,
    val scheduled: Boolean,
    val spec: String,
    val requests: Int,
    /** Уникальных вакансий получено с hh.ru. */
    val scanned: Int,
    /** Прошли фильтры. */
    val matched: Int,
    val added: Int,
    val dropped: Map<String, Int> = emptyMap(),
    /** Пусто — сканирование прошло полностью. */
    val problem: String = "",
)

/** Архив: отчёт о найденных, сохранённый перед очисткой списка. Файлы лежат в filesDir/scan_archive. */
@Serializable
data class ScanArchive(val at: Long, val count: Int, val spec: String, val filters: String, val files: List<String>)

@Serializable
data class ScanData(
    val settings: ScanSettings = ScanSettings(),
    val items: List<ScanItem> = emptyList(),
    val ignored: List<IgnoredCompany> = emptyList(),
    val runs: List<ScanRun> = emptyList(),
    /** Уже показанные вакансии (ключ дубля → когда): другие города той же вакансии скрываются и в следующих сканированиях. */
    val dupKeys: Map<String, Long> = emptyMap(),
    /** Вакансии, убранные пользователем из списка: в следующих сканированиях не возвращаются. */
    val hidden: Set<String> = emptySet(),
    val archives: List<ScanArchive> = emptyList(),
) {
    /** Начало последнего сканирования, где что-то получено: вакансии с таким firstSeen — новые. */
    val lastScanAt: Long get() = runs.lastOrNull { it.scanned > 0 }?.at ?: 0
}

/** hh.ru ограничил доступ (капча или 403) — сканирование прекращаем, расписание ставим на паузу. */
class ScanBlockedException(message: String) : IOException(message)

object ScanFilter {
    fun isIgnored(v: Vacancy, ignored: List<IgnoredCompany>): Boolean = ignored.any {
        if (it.id != null && v.companyId != null) it.id == v.companyId else it.name.isNotBlank() && it.name.equals(v.company, ignoreCase = true)
    }

    /** Причина отсева или null, если вакансия подходит. */
    fun reject(v: Vacancy, s: ScanSettings, ignored: List<IgnoredCompany>, now: Long): String? {
        val top = maxOf(v.salaryFrom ?: 0, v.salaryTo ?: 0)
        val responses = v.totalResponses
        val published = v.publishedAt
        return when {
            isIgnored(v, ignored) -> "компания в игноре"
            published != null && published < now - s.days * 86400L -> "старше ${s.days} дн."
            s.maxResponses > 0 && responses != null && responses >= s.maxResponses -> "откликов ${s.maxResponses}+"
            s.onlyWithSalary && top == 0L -> "без зарплаты"
            s.minSalary > 0 && top > 0 && v.currency in setOf(null, "RUR", "RUB") && top < s.minSalary -> "зарплата ниже"
            !TitleFilter.matches(v.name, s.titleInclude, s.titleExclude) -> "по названию"
            s.skipTests && v.userTestPresent -> "с тестом"
            s.skipLetterRequired && v.letterRequired -> "нужно письмо"
            else -> null
        }
    }

    /** Фильтры словами — для журнала и отчётов. */
    fun describe(s: ScanSettings): String = listOfNotNull(
        s.formats.mapNotNull { WORK_FORMATS[it] }.joinToString("/").ifBlank { null },
        "за ${s.days} дн.",
        if (s.maxResponses > 0) "менее ${s.maxResponses} откликов" else null,
        if (s.onlyWithSalary) "только с зарплатой" else null,
        if (s.minSalary > 0) "от %,d ₽".format(s.minSalary).replace(',', ' ').replace('\u00a0', ' ') else null,
        s.experience.mapNotNull { EXPERIENCE[it] }.joinToString("/").ifBlank { null }?.let { "опыт: $it" },
        s.text.trim().ifBlank { null }?.let { "запрос «$it»" },
        s.titleInclude.trim().ifBlank { null }?.let { "в названии: $it" },
        s.titleExclude.trim().ifBlank { null }?.let { "кроме: $it" },
        if (s.skipTests) "без тестов" else null,
        if (s.skipLetterRequired) "без обязательного письма" else null,
    ).joinToString(", ")
}

/**
 * Обход выдачи hh.ru по специализации. Выдача показывает не больше 2000 вакансий на запрос,
 * поэтому большой запрос делится пополам по профессиям, а одна большая профессия — по опыту.
 */
class ScanEngine(
    /** Загрузить страницу: HTML (или сразу JSON состояния, начинается с «{»), null — такой страницы нет (404). */
    private val fetch: suspend (url: String) -> String?,
    private val pause: suspend () -> Unit,
    private val log: (String) -> Unit = {},
) {
    data class Result(val vacancies: List<Vacancy>, val requests: Int, val problem: String, val blocked: Boolean)

    /** deep — часть уже разделённого запроса: если и она больше 2000, делим её сразу. */
    private data class Part(val roles: List<String>, val experience: List<String>, val deep: Boolean = false)

    /** Разделить запрос: по профессиям пополам, одну профессию — по опыту; null — делить больше нечего. */
    private fun splitOf(p: Part): List<Part>? = when {
        p.roles.size > 1 -> listOf(p.copy(roles = p.roles.take(p.roles.size / 2), deep = true), p.copy(roles = p.roles.drop(p.roles.size / 2), deep = true))
        p.experience.size != 1 -> p.experience.ifEmpty { EXPERIENCE.keys.toList() }.map { p.copy(experience = listOf(it), deep = true) }
        else -> null
    }

    /**
     * matches — проходит ли вакансия фильтры: по ним считается предел s.maxFound.
     * Пока предел не больше 2000, запрос не делится, и вакансии идут от новых к старым по всей сфере.
     */
    suspend fun scan(
        s: ScanSettings, roles: List<String>, now: Long,
        matches: (Vacancy) -> Boolean = { true },
        outOfTime: () -> Boolean = { false },
        progress: (requests: Int, matched: Int) -> Unit = { _, _ -> },
        /** Вакансии очередной страницы — чтобы сохранять найденное сразу, а не в конце. */
        onPage: (List<Vacancy>) -> Unit = {},
    ): Result {
        val found = LinkedHashMap<String, Vacancy>()
        val problems = mutableListOf<String>()
        var requests = 0
        var blocked = false
        val queue = ArrayDeque(listOf(Part(roles, s.experience.toList())))
        fun matched() = found.values.count(matches)
        fun enough() = s.maxFound > 0 && matched() >= s.maxFound
        val split = s.maxFound == 0 || s.maxFound > LIMIT

        suspend fun page(p: Part, n: Int): HhParser.SearchPage? {
            if (requests > 0) pause()
            requests++
            val html = fetch(url(s, p.roles, p.experience, n)) ?: return null
            val raw = if (html.trimStart().startsWith("{")) html else HhParser.stateFromHtml(html)
            val r = raw?.let { HhParser.parseSearch(it, now) }
                ?: throw IOException("на странице hh.ru нет данных выдачи: ${describePage(html)}")
            r.vacancies.forEach { found[it.id] = it }
            onPage(r.vacancies)
            progress(requests, matched())
            return r
        }
        fun stop(): String? = when {
            requests >= s.maxPages -> "достигнут предел запросов (${s.maxPages})"
            outOfTime() -> "вышло время, отведённое системой на фоновую работу"
            else -> null
        }

        try {
            while (queue.isNotEmpty()) {
                if (enough()) break
                stop()?.let { problems += it; queue.clear() }
                val p = queue.removeFirstOrNull() ?: break
                val first = page(p, 0) ?: continue
                val total = first.total ?: first.vacancies.size
                log("профессий ${p.roles.size}, опыт ${p.experience.ifEmpty { listOf("любой") }}: $total вакансий")
                if ((split || p.deep) && total > LIMIT) {
                    val parts = splitOf(p)
                    if (parts != null) { parts.reversed().forEach { queue.addFirst(it) }; continue }
                }
                val pages = (minOf(total, LIMIT) + PER_PAGE - 1) / PER_PAGE
                for (n in 1 until pages) {
                    if (enough()) break
                    val why = stop()
                    if (why != null) { problems += why; queue.clear(); break }
                    val r = page(p, n) ?: break
                    if (r.vacancies.isEmpty()) break
                }
                if (total > LIMIT && !enough() && stop() == null) {
                    // Первые 2000 (самые свежие) пройдены, подходящих мало — добираем остальное частями запроса.
                    val parts = if (p.deep || split) null else splitOf(p)
                    if (parts != null) {
                        log("пройдено $LIMIT из $total, подходящих ${matched()} — делю запрос на ${parts.size} части")
                        parts.reversed().forEach { queue.addFirst(it) }
                    } else problems += "hh.ru показывает не больше $LIMIT вакансий на запрос (здесь $total), делить запрос дальше некуда"
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScanBlockedException) {
            blocked = true
            problems += e.message.orEmpty()
        } catch (e: IOException) {
            problems += e.message ?: e.toString()
        }
        return Result(found.values.toList(), requests, problems.distinct().joinToString("; "), blocked)
    }

    companion object {
        const val LIMIT = 2000

        /** Слова «в названии есть» как запрос hh.ru: «ИИ OR "1С программист" OR аналитик». */
        fun titleQuery(include: String): String? = include.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .takeIf { it.isNotEmpty() }?.joinToString(" OR ") { w -> if (w.contains(' ')) "\"$w\"" else w }

        /** Коротко о странице без выдачи — для лога: размер, заголовок, начало текста. */
        fun describePage(html: String): String {
            val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)?.trim()?.take(120)
            val text = html.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ").replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ").trim().take(200)
            return "${html.length} симв., заголовок «${title ?: "—"}», текст: $text"
        }
        const val PER_PAGE = 100

        fun url(s: ScanSettings, roles: List<String>, experience: List<String>, page: Int): String {
            val q = buildList {
                val titleQuery = if (s.titleToSearch && s.text.isBlank()) titleQuery(s.titleInclude) else null
                if (titleQuery != null) { add("text" to titleQuery); add("search_field" to "name") }
                else if (s.text.isNotBlank()) add("text" to s.text.trim())
                if (s.area.isNotBlank()) add("area" to s.area)
                roles.forEach { add("professional_role" to it) }
                s.formats.forEach { add("work_format" to it) }
                experience.forEach { add("experience" to it) }
                if (s.onlyWithSalary) add("only_with_salary" to "true")
                add("search_period" to s.days.toString())
                add("order_by" to "publication_time")
                add("items_on_page" to PER_PAGE.toString())
                add("page" to page.toString())
            }
            return "https://hh.ru/search/vacancy?" + q.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
        }

        /**
         * Добавить вакансии страницы к сохранённым (сканирование с началом at): новые подходящие — в начало,
         * уже сохранённые обновляются (отклики, зарплата), даже если фильтр они больше не проходят. Повторный вызов безопасен.
         */
        fun mergeItems(d: ScanData, vs: List<Vacancy>, s: ScanSettings, spec: String, at: Long): ScanData {
            val seen = vs.associateBy { it.id }
            val known = d.items.mapTo(HashSet()) { it.vacancy.id }
            val updated = d.items.map { i -> seen[i.vacancy.id]?.let { i.copy(vacancy = it, lastSeen = at) } ?: i }
            var budget = if (s.maxFound > 0) s.maxFound - d.items.count { it.firstSeen == at } else Int.MAX_VALUE
            val keys = if (s.dupMode == DupMode.OFF) HashSet() else d.items.mapNotNullTo(HashSet()) { Dups.key(it.vacancy) }
            if (s.dupMode == DupMode.KEEP_ONE) keys += d.dupKeys.keys
            val toIgnore = LinkedHashMap<String, IgnoredCompany>()
            val fresh = mutableListOf<ScanItem>()
            for (v in vs.distinctBy { it.id }) {
                if (v.id in known || v.id in d.hidden || ScanFilter.reject(v, s, d.ignored, at) != null) continue
                val k = Dups.key(v)
                if (s.dupMode != DupMode.OFF && k != null && !keys.add(k)) {
                    if (s.dupMode == DupMode.IGNORE_COMPANY) toIgnore[v.companyId ?: v.company] = IgnoredCompany(v.companyId, v.company)
                    continue
                }
                if (budget <= 0) continue
                budget--
                fresh += ScanItem(v, spec, at, at)
            }
            return dedupe(d.copy(items = fresh + updated), s, toIgnore.values.toList())
        }

        /** Убрать дубли из сохранённых (оставить отправленную в отклики или найденную раньше) или отправить компании в игнор. */
        fun dedupe(d: ScanData, s: ScanSettings, alsoIgnore: List<IgnoredCompany> = emptyList()): ScanData {
            if (s.dupMode == DupMode.OFF) return d
            val groups = d.items.groupBy { Dups.key(it.vacancy) ?: "id:" + it.vacancy.id }.values.filter { it.size > 1 }
            if (s.dupMode == DupMode.KEEP_ONE) {
                val drop = groups.flatMap { g -> val keep = g.minWith(compareBy<ScanItem>({ if (it.sentAt > 0) 0 else 1 }, { it.firstSeen })); g - keep }
                    .mapTo(HashSet()) { it.vacancy.id }
                val items = d.items.filterNot { it.vacancy.id in drop }
                // Запоминаем показанные: дубли из других городов не вернутся, даже если эту вакансию потом убрать из списка.
                val remembered = d.dupKeys.toMutableMap()
                items.forEach { i -> Dups.key(i.vacancy)?.let { k -> remembered.putIfAbsent(k, i.firstSeen) } }
                return d.copy(items = items, dupKeys = remembered)
            }
            val add = (alsoIgnore + groups.map { IgnoredCompany(it[0].vacancy.companyId, it[0].vacancy.company) })
                .distinctBy { it.id ?: it.name }.filter { c -> d.ignored.none { (it.id ?: it.name) == (c.id ?: c.name) } }
            if (add.isEmpty()) return d
            return d.copy(ignored = d.ignored + add, items = d.items.filterNot { ScanFilter.isIgnored(it.vacancy, add) })
        }

        /** Итог сканирования: дописать вакансии, убрать устаревшие и игнорируемые, записать в журнал. */
        fun merge(d: ScanData, r: Result, s: ScanSettings, spec: String, at: Long, tookSec: Long, scheduled: Boolean): ScanData {
            val dropped = sortedMapOf<String, Int>()
            val keys = HashSet<String>()
            val good = r.vacancies.distinctBy { it.id }.filter { v ->
                val dup = s.dupMode != DupMode.OFF && Dups.key(v)?.let { !keys.add(it) } == true
                val why = ScanFilter.reject(v, s, d.ignored, at) ?: if (dup) "дубль (та же вакансия компании)" else null
                if (why != null) dropped.merge(why, 1, Int::plus)
                why == null
            }
            val m0 = mergeItems(d, r.vacancies, s, spec, at)
            // Память о дублях и скрытых храним дольше списка (вакансия на hh.ru живёт около 30 дней), но не бесконечно.
            val memFrom = at - maxOf(s.keepDays, 60) * 86400L
            val m = m0.copy(dupKeys = m0.dupKeys.filterValues { it >= memFrom }, hidden = m0.hidden.toList().takeLast(20000).toSet())
            val items = m.items.filter { it.lastSeen >= at - s.keepDays * 86400L && !ScanFilter.isIgnored(it.vacancy, m.ignored) }
            val run = ScanRun(at, tookSec, scheduled, spec, r.requests, r.vacancies.size, good.size, items.count { it.firstSeen == at }, dropped, r.problem)
            return m.copy(items = items, runs = (d.runs + run).takeLast(300))
        }
    }
}

/** Обычный HTTP-запрос от имени приложения: без входа, без cookies, без подмены User-Agent под браузер. */
class HhHttp(private val userAgent: String, private val totalTimeoutMs: Long = 60_000) {
    @Volatile private var current: HttpURLConnection? = null
    @Volatile private var aborted = false

    /** Оборвать текущий запрос (кнопка «Стоп»): блокирующее чтение из сети не реагирует на отмену корутины. */
    fun abort() { aborted = true; current?.disconnect() }

    fun get(url: String): String? {
        if (aborted) throw IOException("остановлено")
        val c = URL(url).openConnection() as HttpURLConnection
        current = c
        // Общий предел на запрос: таймаут чтения срабатывает только на паузу между байтами (лог 22.12 08:06 — запрос висел 6 мин).
        val watchdog = java.util.Timer(true).apply { schedule(object : java.util.TimerTask() { override fun run() { c.disconnect() } }, totalTimeoutMs) }
        try {
            c.connectTimeout = 20_000
            c.readTimeout = 40_000
            c.setRequestProperty("User-Agent", userAgent)
            c.setRequestProperty("Accept", "text/html")
            c.setRequestProperty("Accept-Language", "ru")
            val code = c.responseCode
            val final = c.url.toString()
            return when {
                code == 403 || final.contains("captcha") -> throw ScanBlockedException("hh.ru ограничил доступ (HTTP $code${if (final.contains("captcha")) ", капча" else ""})")
                code == 404 -> null
                code != 200 -> throw IOException("hh.ru ответил HTTP $code")
                else -> c.inputStream.bufferedReader().use { it.readText() }
            }
        } catch (e: IOException) {
            if (e is ScanBlockedException) throw e
            throw IOException("запрос к hh.ru не выполнен: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            watchdog.cancel()
            current = null
            c.disconnect()
        }
    }

    companion object {
        /** hh.ru показывает вместо страницы предупреждение о VPN. */
        fun isVpnPage(html: String) = html.contains("VPN мешает работе сайта") || html.contains("Я не использую VPN")
    }
}
