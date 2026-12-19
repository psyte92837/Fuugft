package ru.fuugft.hhauto.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Результат сценария отклика в WebView (assets/hh_apply.js → мост HhBridge.post(json)).
 * status: READY (один тап — всё заполнено, ждём «Отправить» от пользователя), SENT, ALREADY_APPLIED,
 * SKIPPED_TEST, SKIPPED_RELOCATION, EXTERNAL, CAPTCHA, NAVIGATED (страница сменилась — сценарий надо
 * запустить заново на новой странице), UNKNOWN (неизвестный экран — стоп).
 */
@Serializable
data class ApplyOutcome(
    val status: String,
    val detail: String = "",
    val letterFilled: Boolean = false,
    val resumeSelected: Boolean = false,
    val url: String = "",
    /** Видимые data-qa на экране — для диагностики при UNKNOWN. */
    val dataQa: List<String> = emptyList(),
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        fun parse(s: String): ApplyOutcome =
            runCatching { json.decodeFromString(serializer(), s) }.getOrElse { ApplyOutcome("UNKNOWN", "bad json: ${s.take(200)}") }
    }

    fun toStatus(): ApplyStatus? = when (status) {
        "SENT" -> ApplyStatus.SENT
        "ALREADY_APPLIED" -> ApplyStatus.ALREADY_APPLIED
        "SKIPPED_TEST" -> ApplyStatus.SKIPPED_TEST
        "SKIPPED_RELOCATION" -> ApplyStatus.SKIPPED_RELOCATION
        "EXTERNAL" -> ApplyStatus.EXTERNAL
        "CAPTCHA" -> ApplyStatus.CAPTCHA
        "UNKNOWN" -> ApplyStatus.FAILED
        else -> null
    }
}

/** Лимиты сеанса «авто». */
object Limits {
    const val DEFAULT_DAILY = 20
    const val MAX_DAILY = 60

    /** Тихие часы 23:00–8:00 (по местному времени). */
    fun isQuietHour(hour: Int, from: Int = 23, to: Int = 8): Boolean =
        if (from > to) hour >= from || hour < to else hour in from until to

    fun pauseMs(random: kotlin.random.Random = kotlin.random.Random.Default, minSec: Int = 60, maxSec: Int = 180): Long =
        random.nextLong(minSec * 1000L, maxSec * 1000L + 1)
}
