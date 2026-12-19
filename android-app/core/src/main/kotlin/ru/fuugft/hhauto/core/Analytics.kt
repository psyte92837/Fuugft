package ru.fuugft.hhauto.core

/** Сводка по собранным вакансиям и своим откликам. */
data class AnalyticsReport(
    val vacancies: Int,
    val withSalary: Int,
    val salaryMedianRub: Long?,
    val salaryP25Rub: Long?,
    val salaryP75Rub: Long?,
    val salaryByExperience: Map<String, Long>,
    val responsesMedian: Int?,
    val responsesPerDayMedian: Double?,
    val shareJuniorFriendly: Double,
    val shareWithTest: Double,
    val topSkills: List<Pair<String, Int>>,
    val topMissingSkills: List<Pair<String, Int>>,
    val topEmployers: List<Pair<String, Int>>,
    val statusCounts: Map<ApplyStatus, Int>,
    val scoreBuckets: Map<String, Int>,
    val sentByDay: Map<String, Int>,
)

object Analytics {
    private fun <T : Comparable<T>> percentile(sorted: List<T>, p: Double): T? =
        if (sorted.isEmpty()) null else sorted[((sorted.size - 1) * p).toInt()]

    /** Зарплата «на руки» в рублях: середина вилки, gross × 0.87. Только RUR/RUB. */
    fun netRub(v: Vacancy): Long? {
        if (v.currency !in setOf(null, "RUR", "RUB")) return null
        val mid = v.salaryMid ?: return null
        return if (v.salaryGross == true) (mid * 0.87).toLong() else mid
    }

    fun build(
        vacancies: Collection<Vacancy>,
        evaluations: Collection<Evaluation>,
        applications: Collection<Application>,
        nowSec: Long,
        zoneOffsetSec: Int = 3 * 3600,
    ): AnalyticsReport {
        val salaries = vacancies.mapNotNull(::netRub).sorted()
        val byExp = vacancies.groupBy { Prompts.experienceRu(it.experience) }
            .mapValues { (_, l) -> l.mapNotNull(::netRub).sorted() }
            .filterValues { it.size >= 3 }
            .mapValues { (_, l) -> percentile(l, 0.5)!! }
        val responses = vacancies.mapNotNull { it.totalResponses }.sorted()
        val rpd = vacancies.mapNotNull { Filters.responsesPerDay(it, nowSec) }.sorted()
        val n = vacancies.size.coerceAtLeast(1)
        val junior = vacancies.count { it.experience == "noExperience" || it.experience == "between1And3" }
        val skills = vacancies.flatMap { v -> v.keySkills.map { it.trim().lowercase() }.distinct() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(25).map { it.key to it.value }
        val goodEvals = evaluations.filter { it.score >= 60 }
        val missing = goodEvals.flatMap { e -> e.missingSkills.map { it.trim().lowercase() }.distinct() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(20).map { it.key to it.value }
        val employers = vacancies.groupingBy { it.company }.eachCount().entries
            .filter { it.key.isNotBlank() }.sortedByDescending { it.value }.take(15).map { it.key to it.value }
        val latest = applications.groupBy { it.vacancyId }.mapValues { (_, l) -> l.maxBy { it.at } }.values
        val status = latest.groupingBy { it.status }.eachCount()
        val buckets = evaluations.groupBy { it.vacancyId }.mapValues { (_, l) -> l.maxOf { it.score } }.values
            .groupingBy { s -> when { s >= 80 -> "80–100"; s >= 70 -> "70–79"; s >= 50 -> "50–69"; else -> "0–49" } }
            .eachCount()
        val byDay = latest.filter { it.status == ApplyStatus.SENT }
            .groupingBy { java.time.Instant.ofEpochSecond(it.at + zoneOffsetSec).toString().take(10) }
            .eachCount().toSortedMap()
        return AnalyticsReport(
            vacancies = vacancies.size,
            withSalary = salaries.size,
            salaryMedianRub = percentile(salaries, 0.5),
            salaryP25Rub = percentile(salaries, 0.25),
            salaryP75Rub = percentile(salaries, 0.75),
            salaryByExperience = byExp,
            responsesMedian = percentile(responses, 0.5),
            responsesPerDayMedian = percentile(rpd, 0.5),
            shareJuniorFriendly = junior.toDouble() / n,
            shareWithTest = vacancies.count { it.userTestPresent }.toDouble() / n,
            topSkills = skills,
            topMissingSkills = missing,
            topEmployers = employers,
            statusCounts = status,
            scoreBuckets = buckets,
            sentByDay = byDay,
        )
    }
}
