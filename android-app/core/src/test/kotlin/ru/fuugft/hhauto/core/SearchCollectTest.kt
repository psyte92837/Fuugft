package ru.fuugft.hhauto.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchCollectTest {
    private val now = 1_800_000_000L

    @Test fun recognisesSearchUrl() {
        assertTrue(SearchCollect.isSearchUrl("https://hh.ru/search/vacancy?text=kotlin"))
        assertTrue(SearchCollect.isSearchUrl("https://spb.hh.ru/search/vacancy?text=kotlin&area=2"))
        assertFalse(SearchCollect.isSearchUrl("https://hh.ru/vacancy/123"))
        assertFalse(SearchCollect.isSearchUrl("https://evil.example/search/vacancy?hh.ru"))
        assertFalse(SearchCollect.isSearchUrl(null))
    }

    @Test fun keepsUserFiltersAndForcesPaging() {
        val u = SearchCollect.pageUrl("https://hh.ru/search/vacancy?text=1%D0%A1+%D0%BF%D1%80%D0%BE%D0%B3%D1%80%D0%B0%D0%BC%D0%BC%D0%B8%D1%81%D1%82&work_format=REMOTE&experience=between1And3&page=3&search_period=7&hhtmFrom=main", 1)
        assertTrue(u.contains("text=1%D0%A1+%D0%BF%D1%80%D0%BE%D0%B3%D1%80%D0%B0%D0%BC%D0%BC%D0%B8%D1%81%D1%82"), u)
        assertTrue("work_format=REMOTE" in u && "experience=between1And3" in u)
        assertTrue("page=1" in u && "page=3" !in u && "items_on_page=50" in u && "order_by=publication_time" in u)
        assertTrue("search_period=30" in u && "search_period=7" !in u && "hhtmFrom" !in u)
    }

    @Test fun filtersByAgeAndLimit() {
        val vs = (0 until 300).map { Vacancy(id = "$it", name = "v$it", publishedAt = now - it * 3600L * 2) } // каждые 2 часа
        val r = SearchCollect.filter(vs + vs.take(5), now, days = 10, max = 200)
        assertEquals(121, r.size) // 0..240 ч включительно, шаг 2 ч
        assertEquals(200, SearchCollect.filter(vs, now, days = 30, max = 200).size)
    }

    @Test fun needMore() {
        val full = (0 until 50).map { Vacancy(id = "$it", name = "", publishedAt = now - it * 60L) }
        assertTrue(SearchCollect.needMore(full, 50, now))
        assertFalse(SearchCollect.needMore(full.take(20), 20, now))
        assertFalse(SearchCollect.needMore(full, 200, now))
        val old = full.map { it.copy(publishedAt = now - 11 * 86400L) }
        assertFalse(SearchCollect.needMore(old, 50, now))
    }

    @Test fun outcome() {
        assertEquals(ApplyStatus.SKIPPED_TEST, ApplyOutcome.parse("{\"status\":\"SKIPPED_TEST\"}").toStatus())
        assertEquals(ApplyStatus.FAILED, ApplyOutcome.parse("oops").toStatus())
    }
}
