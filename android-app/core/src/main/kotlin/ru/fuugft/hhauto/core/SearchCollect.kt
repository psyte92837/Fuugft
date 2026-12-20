package ru.fuugft.hhauto.core

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Сбор вакансий по текущему поиску пользователя на hh.ru. */
object SearchCollect {
    const val DEFAULT_DAYS = 10
    const val DEFAULT_MAX = 200
    private const val PER_PAGE = 50

    fun isSearchUrl(url: String?): Boolean = runCatching {
        val u = URI(url ?: return false)
        (u.host == "hh.ru" || u.host?.endsWith(".hh.ru") == true) && u.path.startsWith("/search/vacancy")
    }.getOrDefault(false)

    /**
     * Адрес страницы выдачи на основе поиска пользователя: те же фильтры, но сортировка по дате,
     * 50 на страницу, период 30 дней (у hh.ru нет периода 10 дней — лишнее отсекается по дате).
     */
    fun pageUrl(searchUrl: String, page: Int): String {
        val u = URI(searchUrl)
        val params = (u.rawQuery ?: "").split('&').filter { it.isNotBlank() }.map {
            val k = it.substringBefore('=')
            val v = it.substringAfter('=', "")
            URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8")
        }.filter { (k, _) -> k !in setOf("page", "items_on_page", "order_by", "search_period", "hhtmFrom", "hhtmFromLabel") }
        val q = params + listOf(
            "order_by" to "publication_time",
            "search_period" to "30",
            "items_on_page" to PER_PAGE.toString(),
            "page" to page.toString(),
        )
        return "https://hh.ru/search/vacancy?" + q.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }
    }

    /** Вакансии не старше days дней, без повторов, не больше max. */
    fun filter(all: List<Vacancy>, nowSec: Long, days: Int = DEFAULT_DAYS, max: Int = DEFAULT_MAX, keep: (Vacancy) -> Boolean = { true }): List<Vacancy> {
        val from = nowSec - days * 86400L
        return all.distinctBy { it.id }.filter { (it.publishedAt ?: nowSec) >= from && keep(it) }.take(max)
    }

    /** Нужно ли грузить следующую страницу: страница полная и последняя вакансия ещё в периоде. */
    fun needMore(page: List<Vacancy>, collected: Int, nowSec: Long, days: Int = DEFAULT_DAYS, max: Int = DEFAULT_MAX): Boolean {
        if (collected >= max || page.size < PER_PAGE) return false
        val oldest = page.mapNotNull { it.publishedAt }.minOrNull() ?: return true
        return oldest >= nowSec - days * 86400L
    }
}
