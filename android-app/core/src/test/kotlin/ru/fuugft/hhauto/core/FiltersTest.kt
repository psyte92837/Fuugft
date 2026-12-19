package ru.fuugft.hhauto.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FiltersTest {
    private val now = 1_800_000_000L
    private val p = SearchProfile(id = "p", name = "p", text = "kotlin", minSalary = 150_000, maxResponses = 500,
        excludeWords = listOf("стажёр"), blacklistEmployers = listOf("Рога"))
    private fun v(f: Vacancy.() -> Vacancy = { this }) =
        Vacancy(id = "1", name = "Android", company = "ООО Ромашка", salaryFrom = 200_000, currency = "RUR",
            publishedAt = now - 3600, totalResponses = 10).f()

    @Test fun pass() { assertIs<FilterResult.Pass>(Filters.check(v(), p, emptySet(), now)) }

    @Test fun testVacancyIsSkipped() {
        val r = Filters.check(v { copy(userTestPresent = true) }, p, emptySet(), now)
        assertIs<FilterResult.Reject>(r)
        assertEquals(ApplyStatus.SKIPPED_TEST, r.status)
    }

    @Test fun rejects() {
        fun st(x: Vacancy, handled: Set<String> = emptySet()) = (Filters.check(x, p, handled, now) as FilterResult.Reject).reason
        assertTrue(st(v(), setOf("1")).contains("уже"))
        assertTrue(st(v { copy(company = "Рога и копыта") }).contains("чёрном"))
        assertTrue(st(v { copy(name = "Стажёр Android") }).contains("исключающее"))
        assertTrue(st(v { copy(salaryFrom = 100_000) }).contains("зарплата"))
        assertTrue(st(v { copy(publishedAt = now - 30 * 86400) }).contains("старше"))
        assertTrue(st(v { copy(totalResponses = 900) }).contains("откликов"))
    }

    @Test fun priorityPrefersFreshLowCompetition() {
        val fresh = Filters.priority(75, v { copy(totalResponses = 5) }, now)
        val crowded = Filters.priority(75, v { copy(totalResponses = 2500, publishedAt = now - 6 * 86400) }, now)
        assertTrue(fresh > crowded)
    }

    @Test fun searchUrl() {
        val u = SearchUrl.build(p.copy(text = "1С программист", experience = "between1And3"), 2)
        assertTrue(u.startsWith("https://hh.ru/search/vacancy?text=1%D0%A1+"))
        assertTrue("work_format=REMOTE" in u && "page=2" in u && "experience=between1And3" in u && "salary=150000" in u)
    }

    @Test fun quietHours() {
        assertTrue(Limits.isQuietHour(23)); assertTrue(Limits.isQuietHour(3)); assertTrue(!Limits.isQuietHour(8)); assertTrue(!Limits.isQuietHour(15))
    }
}
