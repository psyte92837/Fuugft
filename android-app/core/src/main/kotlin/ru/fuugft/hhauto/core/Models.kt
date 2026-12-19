package ru.fuugft.hhauto.core

import kotlinx.serialization.Serializable

/** Вакансия из выдачи hh.ru. */
@Serializable
data class Vacancy(
    val id: String,
    val name: String,
    val company: String = "",
    val companyId: String? = null,
    val area: String = "",
    val salaryFrom: Long? = null,
    val salaryTo: Long? = null,
    val currency: String? = null,
    val salaryGross: Boolean? = null,
    /** noExperience | between1And3 | between3And6 | moreThan6 */
    val experience: String? = null,
    /** REMOTE | HYBRID | ON_SITE ... */
    val workFormats: List<String> = emptyList(),
    /** Время публикации, epoch seconds. */
    val publishedAt: Long? = null,
    val totalResponses: Int? = null,
    /** Работодатель требует пройти тест — такие вакансии пропускаются. */
    val userTestPresent: Boolean = false,
    /** Сопроводительное письмо обязательно. */
    val letterRequired: Boolean = false,
    val description: String? = null,
    val keySkills: List<String> = emptyList(),
    val fetchedAt: Long = 0,
) {
    val url: String get() = "https://hh.ru/vacancy/$id"

    fun salaryText(): String {
        if (salaryFrom == null && salaryTo == null) return ""
        val cur = when (currency) { null, "RUR", "RUB" -> "₽"; else -> currency }
        fun f(x: Long) = "%,d".format(x).replace(',', ' ')
        return listOfNotNull(salaryFrom?.let { "от ${f(it)}" }, salaryTo?.let { "до ${f(it)}" }).joinToString(" ") + " $cur"
    }
}

@Serializable
data class Resume(
    /** Хеш резюме из URL https://hh.ru/resume/<hash>. */
    val hash: String,
    val title: String,
)

@Serializable
enum class ApplyStatus {
    SENT,
    ALREADY_APPLIED,
    SKIPPED_TEST,
    SKIPPED_LETTER,
    SKIPPED_RELOCATION,
    EXTERNAL,
    CAPTCHA,
    FAILED,
    CANCELLED,
    LOGIN,
}

fun ApplyStatus.ru(): String = when (this) {
    ApplyStatus.SENT -> "отправлен"
    ApplyStatus.ALREADY_APPLIED -> "уже откликались"
    ApplyStatus.SKIPPED_TEST -> "пропущено: тест"
    ApplyStatus.SKIPPED_LETTER -> "пропущено: нужно письмо"
    ApplyStatus.SKIPPED_RELOCATION -> "пропущено: другая страна"
    ApplyStatus.EXTERNAL -> "пропущено: отклик на сайте работодателя"
    ApplyStatus.CAPTCHA -> "капча — остановлено"
    ApplyStatus.FAILED -> "пропущено: ошибка"
    ApplyStatus.CANCELLED -> "остановлено"
    ApplyStatus.LOGIN -> "нет входа в hh.ru"
}

/** Запись журнала откликов. */
@Serializable
data class Application(
    val vacancyId: String,
    val title: String,
    val company: String,
    val resumeHash: String?,
    val status: ApplyStatus,
    val detail: String? = null,
    val withLetter: Boolean = false,
    val at: Long = 0,
)
