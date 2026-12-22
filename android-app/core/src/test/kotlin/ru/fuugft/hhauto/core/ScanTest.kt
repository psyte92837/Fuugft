package ru.fuugft.hhauto.core

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScanTest {
    private val html = javaClass.getResource("/serp_it_remote.html")!!.readText()
    private val now = 1_766_400_000L

    @Test fun stateFromRealHtml() {
        val raw = assertNotNull(HhParser.stateFromHtml(html))
        val p = assertNotNull(HhParser.parseSearch(raw, now))
        assertTrue(p.vacancies.size >= 20, "вакансий ${p.vacancies.size}")
        assertTrue((p.total ?: 0) > 0)
        assertTrue(p.vacancies.all { it.id.isNotBlank() && it.name.isNotBlank() })
        assertTrue(p.vacancies.any { it.totalResponses != null })
        assertTrue(p.vacancies.any { it.companyId != null })
    }

    @Test fun urlHasFilters() {
        val u = ScanEngine.url(ScanSettings(onlyWithSalary = true, text = "1С ERP"), listOf("96", "10"), listOf("between1And3"), 3)
        assertTrue(u.startsWith("https://hh.ru/search/vacancy?"))
        listOf("area=113", "professional_role=96", "professional_role=10", "work_format=REMOTE", "experience=between1And3",
            "only_with_salary=true", "search_period=10", "items_on_page=100", "page=3", "text=1%D0%A1+ERP").forEach {
            assertTrue(u.contains(it), "$it в $u")
        }
    }

    private fun v(id: String, responses: Int? = 10, salary: Long? = null, company: String = "A", cid: String? = "1", age: Long = 86400, name: String = "Kotlin разработчик $id", test: Boolean = false) =
        Vacancy(id = id, name = name, company = company, companyId = cid, salaryFrom = salary, totalResponses = responses, publishedAt = now - age, userTestPresent = test)

    @Test fun filterRules() {
        val s = ScanSettings()
        assertNull(ScanFilter.reject(v("1"), s, emptyList(), now))
        assertEquals("откликов 400+", ScanFilter.reject(v("1", responses = 400), s, emptyList(), now))
        assertNull(ScanFilter.reject(v("1", responses = 399), s, emptyList(), now))
        assertEquals("старше 10 дн.", ScanFilter.reject(v("1", age = 11 * 86400), s, emptyList(), now))
        assertEquals("без зарплаты", ScanFilter.reject(v("1"), s.copy(onlyWithSalary = true), emptyList(), now))
        assertEquals("зарплата ниже", ScanFilter.reject(v("1", salary = 100_000), s.copy(minSalary = 150_000), emptyList(), now))
        assertNull(ScanFilter.reject(v("1"), s.copy(minSalary = 150_000), emptyList(), now))
        assertEquals("компания в игноре", ScanFilter.reject(v("1"), s, listOf(IgnoredCompany("1", "A")), now))
        assertEquals("компания в игноре", ScanFilter.reject(v("1", cid = null), s, listOf(IgnoredCompany(null, "a")), now))
        assertNull(ScanFilter.reject(v("1", cid = "2"), s, listOf(IgnoredCompany("1", "A")), now))
        assertEquals("по названию", ScanFilter.reject(v("1"), s.copy(titleExclude = "kotlin"), emptyList(), now))
        assertEquals("с тестом", ScanFilter.reject(v("1", test = true), s.copy(skipTests = true), emptyList(), now))
        assertNull(ScanFilter.reject(v("1", responses = 5000), s.copy(maxResponses = 0), emptyList(), now))
    }

    /** Поддельная выдача: totals по набору профессий/опыту, страницы по 100. */
    private fun fake(totals: (roles: List<String>, exp: List<String>) -> Int, calls: MutableList<String>) = ScanEngine(
        fetch = { url ->
            calls += url
            val q = url.substringAfter('?').split('&').map { it.substringBefore('=') to it.substringAfter('=') }
            val roles = q.filter { it.first == "professional_role" }.map { it.second }
            val exp = q.filter { it.first == "experience" }.map { it.second }
            val page = q.first { it.first == "page" }.second.toInt()
            val total = totals(roles, exp)
            val n = (minOf(total, ScanEngine.LIMIT) - page * 100).coerceIn(0, 100)
            val items = (0 until n).joinToString(",") { i ->
                val id = "${roles.joinToString("_")}-${exp.joinToString("_")}-${page * 100 + i}"
                """{"vacancyId":"$id","name":"V $id","company":{"id":"1","visibleName":"C"},"totalResponsesCount":3}"""
            }
            """<html><template id="HH-Lux-InitialState">{&quot;vacancySearchResult&quot;:{&quot;totalResults&quot;:$total,&quot;vacancies&quot;:[${items.replace("\"", "&quot;")}]}}</template></html>"""
        },
        pause = {},
    )

    @Test fun splitsBigQueries() = runBlocking {
        val calls = mutableListOf<String>()
        // 4 профессии по 900, кроме "c" — 3000 (делится по опыту, 750 на каждый)
        val e = fake({ roles, exp ->
            if (exp.size == 1) 750 else roles.sumOf { if (it == "c") 3000 else 900 as Int }
        }, calls)
        val r = e.scan(ScanSettings(maxFound = 0), listOf("a", "b", "c", "d"), now)
        assertEquals("", r.problem)
        // + первые страницы трёх разделённых запросов (в подделке у них свои id)
        assertEquals(900 + 900 + 4 * 750 + 900 + 3 * 100, r.vacancies.size)
        assertEquals(r.requests, calls.size)
    }

    @Test fun stopsAtPageLimit() = runBlocking {
        val calls = mutableListOf<String>()
        val r = fake({ _, _ -> 1500 }, calls).scan(ScanSettings(maxPages = 5, maxFound = 0), listOf("a"), now)
        assertEquals(5, r.requests)
        assertEquals(500, r.vacancies.size)
        assertTrue(r.problem.contains("предел"))
    }

    @Test fun blockedStops() = runBlocking {
        var n = 0
        val e = ScanEngine(fetch = { if (++n > 1) throw ScanBlockedException("капча") else null }, pause = {})
        val r = e.scan(ScanSettings(), listOf("a"), now)
        assertTrue(!r.blocked)
        val e2 = ScanEngine(fetch = { throw ScanBlockedException("hh.ru ограничил доступ") }, pause = {})
        val r2 = e2.scan(ScanSettings(), listOf("a"), now)
        assertTrue(r2.blocked)
        assertEquals(1, r2.requests)
    }

    @Test fun stopsAtMaxFoundWithoutSplitting() = runBlocking {
        val calls = mutableListOf<String>()
        val r = fake({ roles, _ -> roles.size * 900 }, calls).scan(ScanSettings(maxFound = 250), listOf("a", "b", "c"), now)
        assertEquals(3, r.requests)
        assertEquals(300, r.vacancies.size)
        assertTrue(calls.all { it.contains("professional_role=a&professional_role=b&professional_role=c") })
        // фильтр: подходит каждая вторая — нужно больше страниц
        val calls2 = mutableListOf<String>()
        val r2 = fake({ roles, _ -> roles.size * 900 }, calls2).scan(ScanSettings(maxFound = 250), listOf("a", "b", "c"), now,
            matches = { it.id.last().digitToInt() % 2 == 0 })
        assertEquals(5, r2.requests)
    }

    @Test fun acceptsRawStateAndDescribesBadPage() = runBlocking {
        val state = HhParser.stateFromHtml(html)!!
        val r = ScanEngine(fetch = { state }, pause = {}).scan(ScanSettings(maxFound = 1), listOf("a"), now)
        assertTrue(r.vacancies.isNotEmpty() && r.problem.isEmpty(), r.problem)
        val bad = ScanEngine(fetch = { "<html><head><title>DDoS-Guard</title><script>var x=1</script></head><body><p>Checking your browser</p></body></html>" }, pause = {})
            .scan(ScanSettings(), listOf("a"), now)
        assertTrue(HhHttp.isVpnPage("HeadHunter Ищу работу VPN мешает работе сайта Отключите его") && !HhHttp.isVpnPage(html))
        // страница с блоком данных, но без выдачи (как предупреждение о VPN) — ошибка, а не пустой успех
        val noSerp = ScanEngine(fetch = { "<template id=\"HH-Lux-InitialState\">{&quot;redirectConfig&quot;:{}}</template>" }, pause = {}).scan(ScanSettings(), listOf("a"), now)
        assertTrue(noSerp.problem.contains("нет данных выдачи"))
        assertTrue(bad.problem.contains("DDoS-Guard") && bad.problem.contains("Checking your browser") && !bad.problem.contains("var x"), bad.problem)
    }

    @Test fun duplicates() {
        assertEquals(Dups.title("Менеджер по продажам (Казань)", "Казань"), Dups.title("Менеджер  по продажам — г. Москва", "Москва"))
        val a = v("1", name = "Оператор call-центра (Москва)").copy(area = "Москва")
        val b = v("2", name = "Оператор call-центра (Казань)").copy(area = "Казань")
        val c = v("3", name = "Java разработчик").copy(area = "Казань")
        val other = v("4", name = "Оператор call-центра", cid = "9", company = "Z")
        val s = ScanSettings()
        val keep = ScanEngine.merge(ScanData(), ScanEngine.Result(listOf(a, b, c, other), 1, "", false), s, "IT", now, 1, false)
        assertEquals(listOf("1", "3", "4"), keep.items.map { it.vacancy.id })
        assertEquals(1, keep.runs.last().dropped["дубль (та же вакансия компании)"])
        val ign = ScanEngine.merge(ScanData(), ScanEngine.Result(listOf(a, b, c, other), 1, "", false), s.copy(dupMode = DupMode.IGNORE_COMPANY), "IT", now, 1, false)
        assertEquals(listOf("4"), ign.items.map { it.vacancy.id })
        assertEquals(listOf("1"), ign.ignored.map { it.id })
        val off = ScanEngine.merge(ScanData(), ScanEngine.Result(listOf(a, b, c, other), 1, "", false), s.copy(dupMode = DupMode.OFF), "IT", now, 1, false)
        assertEquals(4, off.items.size)
        // уже сохранённые дубли: остаётся отправленная в отклики
        val saved = ScanData(items = listOf(ScanItem(a, "IT", now - 10, now - 10), ScanItem(b, "IT", now - 5, now - 5, sentAt = now)))
        assertEquals(listOf("2"), ScanEngine.dedupe(saved, s).items.map { it.vacancy.id })
        // показанная один раз: другой город не возвращается, даже если показанную убрали из списка
        val removed = keep.copy(items = keep.items.filterNot { it.vacancy.id == "1" }, hidden = setOf("1"))
        val d = v("5", name = "Оператор call-центра (Самара)").copy(area = "Самара")
        val next = ScanEngine.merge(removed, ScanEngine.Result(listOf(a, b, d), 1, "", false), s, "IT", now + 100, 1, false)
        assertEquals(listOf("3", "4"), next.items.map { it.vacancy.id })
        // компания при этом не в игноре: другие её вакансии показываются
        val e = v("6", name = "Тестировщик")
        assertTrue("6" in ScanEngine.merge(next, ScanEngine.Result(listOf(e), 1, "", false), s, "IT", now + 200, 1, false).items.map { it.vacancy.id })
    }

    @Test fun splitsAfterFirst2000WhenNotEnough() = runBlocking {
        val calls = mutableListOf<String>()
        // всего 3000 по двум профессиям (1500+1500); подходит только «b» — первых 2000 мало, запрос делится
        val e = fake({ roles, _ -> roles.size * 1500 }, calls)
        val r = e.scan(ScanSettings(maxFound = 1500), listOf("a", "b"), now, matches = { it.id.startsWith("b-") })
        assertEquals("", r.problem)
        assertEquals(1500, r.vacancies.count { it.id.startsWith("b-") })
        assertEquals(20 + 15 + 15, r.requests)
        // одна профессия и опыт: деление по опыту
        val r2 = fake({ _, exp -> if (exp.size == 1) 600 else 3000 }, mutableListOf()).scan(ScanSettings(maxFound = 2500), listOf("a"), now, matches = { "_" !in it.id.substringAfter('-').substringBefore('-') && it.id.substringAfter('-').substringBefore('-').isNotEmpty() })
        assertEquals("", r2.problem)
        assertEquals(2400, r2.vacancies.count { it.id.substringAfter('-').substringBefore('-').isNotEmpty() })
    }

    @Test fun titleWordsGoToSearch() {
        assertEquals("ИИ OR \"1С программист\" OR аналитик", ScanEngine.titleQuery("ИИ, 1С программист ,аналитик"))
        val u = ScanEngine.url(ScanSettings(titleInclude = "ИИ, аналитик"), listOf("96"), emptyList(), 0)
        assertTrue(u.contains("text=%D0%98%D0%98+OR+%D0%B0%D0%BD%D0%B0%D0%BB%D0%B8%D1%82%D0%B8%D0%BA") && u.contains("search_field=name"), u)
        assertTrue(!ScanEngine.url(ScanSettings(titleInclude = "ИИ", titleToSearch = false), listOf("96"), emptyList(), 0).contains("search_field"))
        assertTrue(ScanEngine.url(ScanSettings(titleInclude = "ИИ", text = "kotlin"), listOf("96"), emptyList(), 0).contains("text=kotlin"))
    }

    @Test fun mergeKeepsNewAndUpdates() {
        val s = ScanSettings()
        val d0 = ScanData(items = listOf(ScanItem(v("old", responses = 5), "IT", now - 1000, now - 1000)))
        val r = ScanEngine.Result(listOf(v("old", responses = 50), v("new"), v("busy", responses = 900)), 1, "", false)
        val d1 = ScanEngine.merge(d0, r, s, "IT", now, 5, false)
        assertEquals(listOf("new", "old"), d1.items.map { it.vacancy.id })
        assertEquals(50, d1.items.first { it.vacancy.id == "old" }.vacancy.totalResponses)
        assertEquals(now, d1.items.first { it.vacancy.id == "new" }.firstSeen)
        val run = d1.runs.single()
        assertEquals(1, run.added); assertEquals(2, run.matched); assertEquals(mapOf("откликов 400+" to 1), run.dropped)
        // постраничное сохранение даёт тот же итог, повтор не дублирует
        val p1 = ScanEngine.mergeItems(d0, listOf(v("new")), s, "IT", now)
        val p2 = ScanEngine.mergeItems(p1, listOf(v("old", responses = 50), v("new"), v("busy", responses = 900)), s, "IT", now)
        assertEquals(listOf("new", "old"), p2.items.map { it.vacancy.id })
        assertEquals(d1.items.map { it.vacancy.id }, ScanEngine.merge(p2, r, s, "IT", now, 5, false).items.map { it.vacancy.id })
        assertEquals(1, ScanEngine.merge(p2, r, s, "IT", now, 5, false).runs.last().added)
        // предел maxFound учитывает уже сохранённые в этом сканировании
        val lim = ScanEngine.mergeItems(ScanEngine.mergeItems(ScanData(), listOf(v("a"), v("b")), s.copy(maxFound = 3), "IT", now), listOf(v("c"), v("d")), s.copy(maxFound = 3), "IT", now)
        assertEquals(3, lim.items.size)
        // старое, не встречавшееся дольше keepDays, удаляется
        val d2 = ScanEngine.merge(d1, ScanEngine.Result(emptyList(), 1, "", false), s.copy(keepDays = 1), "IT", now + 2 * 86400, 1, true)
        assertTrue(d2.items.isEmpty())
    }
}

class ScanReportTest {
    private val now = 1_766_400_000L
    private val items = listOf(
        ScanItem(Vacancy("1", "Kotlin <dev>", company = "A&B", salaryFrom = 100_000, salaryTo = 200_000, totalResponses = 10, experience = "between1And3", workFormats = listOf("REMOTE"), publishedAt = now), "IT", now, now, sentAt = now),
        ScanItem(Vacancy("2", "QA; \"ручной\"", company = "C", totalResponses = 300, experience = "noExperience", publishedAt = now - 86400), "IT", now, now),
        ScanItem(Vacancy("3", "Go", company = "C", salaryFrom = 300_000, currency = "RUR", totalResponses = 50, publishedAt = now), "IT", now, now),
    )

    @Test fun stats() {
        val s = ScanReport.stats(items, java.util.TimeZone.getTimeZone("UTC"))
        assertEquals(3, s.count); assertEquals(2, s.withSalary); assertEquals(150_000, s.p25); assertEquals(50, s.medianResponses)
        assertEquals("C" to 2, s.topCompanies.first())
    }

    @Test fun htmlEscapes() {
        val h = ScanReport.html("Отчёт", "удалённо", items, now)
        assertTrue(h.contains("Kotlin &lt;dev&gt;") && h.contains("A&amp;B") && h.contains("https://hh.ru/vacancy/1"))
        assertTrue(!h.contains("<dev>"))
    }

    @Test fun csvQuotes() {
        val c = ScanReport.csv(items)
        assertTrue(c.startsWith("\uFEFFВакансия;"))
        assertTrue(c.contains("\"QA; \"\"ручной\"\"\""))
        assertEquals(4, c.trim().lines().size)
    }

    @Test fun xlsxIsValidZipXml() {
        val bytes = ScanReport.xlsx("Отчёт", "удалённо", items, now)
        val names = mutableListOf<String>()
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            val f = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            while (e != null) {
                names += e.name
                f.newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(z.readBytes().toString(Charsets.UTF_8))))
                e = z.nextEntry
            }
        }
        assertTrue("xl/worksheets/sheet1.xml" in names && "[Content_Types].xml" in names)
    }
}

class RedactTest {
    @Test fun redacts() {
        val s = """{"xsrfToken":"abcDEF1234567890","_xsrf": "zzzzzzzzzz"} <input name="_xsrf" value="tok123456789"> &quot;_xsrf&quot;:&quot;qwertyuiop12&quot;
            mail: Ivan.Petrov@gmail.com, support@hh.ru, тел. +7 (912) 345-67-89, 89123456789, id 123456789012"""
        val r = Redact.text(s)
        listOf("abcDEF1234567890", "zzzzzzzzzz", "tok123456789", "qwertyuiop12", "Ivan.Petrov", "345-67-89", "89123456789").forEach {
            assertTrue(it !in r, "$it остался: $r")
        }
        assertTrue("support@hh.ru" in r && "123456789012" in r)
    }
}
