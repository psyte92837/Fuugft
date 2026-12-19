package ru.fuugft.hhauto.core

import java.net.URLEncoder
import kotlin.math.ln
import kotlin.math.max

object SearchUrl {
    fun build(p: SearchProfile, page: Int): String {
        val q = mutableListOf(
            "text" to p.text,
            "area" to p.area,
            "order_by" to "publication_time",
            "search_period" to p.maxAgeDays.coerceIn(1, 30).toString(),
            "items_on_page" to "50",
            "page" to page.toString(),
        )
        if (p.workFormat.isNotBlank()) q += "work_format" to p.workFormat
        if (p.experience.isNotBlank()) q += "experience" to p.experience
        if (p.minSalary != null) q += "salary" to p.minSalary.toString()
        if (p.onlyWithSalary) q += "only_with_salary" to "true"
        return "https://hh.ru/search/vacancy?" + q.joinToString("&") { (k, v) ->
            "$k=" + URLEncoder.encode(v, "UTF-8")
        }
    }
}

sealed class FilterResult {
    data object Pass : FilterResult()
    data class Reject(val status: ApplyStatus, val reason: String) : FilterResult()
}

/** Жёсткие фильтры до вызова ИИ. */
object Filters {
    fun check(
        v: Vacancy,
        p: SearchProfile,
        alreadyHandled: Set<String>,
        nowSec: Long,
    ): FilterResult {
        if (v.id in alreadyHandled) return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "уже обработана")
        // Правило: вакансии с тестовым заданием пропускаем полностью.
        if (v.userTestPresent) return FilterResult.Reject(ApplyStatus.SKIPPED_TEST, "работодатель требует тест (userTestPresent)")
        val company = v.company.lowercase()
        p.blacklistEmployers.firstOrNull { it.isNotBlank() && company.contains(it.trim().lowercase()) }?.let {
            return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "работодатель в чёрном списке: $it")
        }
        val hay = (v.name + " " + (v.description ?: "")).lowercase()
        p.excludeWords.firstOrNull { it.isNotBlank() && hay.contains(it.trim().lowercase()) }?.let {
            return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "исключающее слово: $it")
        }
        if (p.minSalary != null && v.currency in setOf(null, "RUR", "RUB")) {
            val top = v.salaryTo ?: v.salaryFrom
            if (top != null && top < p.minSalary) {
                return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "зарплата ниже минимума")
            }
        }
        if (p.onlyWithSalary && v.salaryMid == null) {
            return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "без зарплаты")
        }
        v.publishedAt?.let { pub ->
            if (nowSec - pub > p.maxAgeDays * 86400L) return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "старше ${p.maxAgeDays} дн.")
        }
        v.totalResponses?.let { r ->
            if (r > p.maxResponses) return FilterResult.Reject(ApplyStatus.SKIPPED_FILTER, "откликов $r > ${p.maxResponses}")
        }
        return FilterResult.Pass
    }

    /** Отклики в день с момента публикации — индекс конкуренции. */
    fun responsesPerDay(v: Vacancy, nowSec: Long): Double? {
        val r = v.totalResponses ?: return null
        val pub = v.publishedAt ?: return null
        val days = max(0.5, (nowSec - pub) / 86400.0)
        return r / days
    }

    /**
     * Итоговый приоритет: оценка ИИ с поправкой на свежесть и конкуренцию.
     * Свежая вакансия с малым числом откликов поднимается выше.
     */
    fun priority(score: Int, v: Vacancy, nowSec: Long): Double {
        val ageDays = v.publishedAt?.let { (nowSec - it) / 86400.0 } ?: 3.0
        val freshness = (7.0 - ageDays.coerceIn(0.0, 7.0)) / 7.0 // 1 — только что, 0 — неделя
        val competition = v.totalResponses?.let { ln(1.0 + it) / ln(1.0 + 3000.0) }?.coerceIn(0.0, 1.0) ?: 0.5
        return score + 8 * freshness - 10 * competition
    }
}
