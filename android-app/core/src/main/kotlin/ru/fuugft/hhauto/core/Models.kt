package ru.fuugft.hhauto.core

import kotlinx.serialization.Serializable

/** Вакансия, собранная из выдачи или страницы вакансии hh.ru. */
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
    val userTestPresent: Boolean = false,
    val letterRequired: Boolean = false,
    val description: String? = null,
    val keySkills: List<String> = emptyList(),
    val fetchedAt: Long = 0,
    val profileId: String? = null,
) {
    val url: String get() = "https://hh.ru/vacancy/$id"

    /** Средняя зарплата (середина вилки), в валюте вакансии. */
    val salaryMid: Long?
        get() = when {
            salaryFrom != null && salaryTo != null -> (salaryFrom + salaryTo) / 2
            else -> salaryFrom ?: salaryTo
        }
}

@Serializable
data class Resume(
    /** Хеш резюме из URL https://hh.ru/resume/<hash>. */
    val hash: String,
    val title: String,
    val text: String = "",
    val updatedAt: Long = 0,
)

@Serializable
enum class ApplyMode { ONE_TAP, AUTO }

@Serializable
data class SearchProfile(
    val id: String,
    val name: String,
    val text: String,
    /** 113 — Россия. */
    val area: String = "113",
    /** Пусто — любой. Значения hh.ru: REMOTE, HYBRID, ON_SITE, FIELD_WORK. */
    val workFormat: String = "REMOTE",
    /** Пусто — любой. noExperience | between1And3 | between3And6 | moreThan6 */
    val experience: String = "",
    val minSalary: Long? = null,
    val onlyWithSalary: Boolean = false,
    val excludeWords: List<String> = emptyList(),
    val blacklistEmployers: List<String> = emptyList(),
    val maxResponses: Int = 1500,
    val maxAgeDays: Int = 7,
    val scoreThreshold: Int = 70,
    val pages: Int = 3,
    val mode: ApplyMode = ApplyMode.ONE_TAP,
    val resumeHashes: List<String> = emptyList(),
    val enabled: Boolean = true,
)

@Serializable
data class Evaluation(
    val vacancyId: String,
    val resumeHash: String,
    val score: Int,
    val verdict: String,
    val matchedSkills: List<String> = emptyList(),
    val missingSkills: List<String> = emptyList(),
    val redFlags: List<String> = emptyList(),
    val reason: String = "",
    val createdAt: Long = 0,
)

@Serializable
enum class ApplyStatus {
    QUEUED,
    SENT,
    ALREADY_APPLIED,
    SKIPPED_TEST,
    SKIPPED_RELOCATION,
    SKIPPED_FILTER,
    SKIPPED_BY_USER,
    EXTERNAL,
    CAPTCHA,
    FAILED,
}

@Serializable
data class Application(
    val vacancyId: String,
    val resumeHash: String?,
    val status: ApplyStatus,
    val mode: ApplyMode? = null,
    val letter: String? = null,
    val score: Int? = null,
    val reason: String? = null,
    val at: Long = 0,
)
