package ru.fuugft.hhauto.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Результат сценария отклика в WebView (assets/hh_apply.js → мост HhBridge.post(json)).
 * status: SENT, ALREADY_APPLIED, SKIPPED_TEST, SKIPPED_RELOCATION, EXTERNAL, CAPTCHA,
 * CANCELLED, UNKNOWN (неизвестный экран или ошибка).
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
    /** JSON-снимок страницы (кнопки, поля, HTML формы) — только для лог-файла. */
    val snapshot: String = "",
    /** HTTP-код ответа hh.ru (прямой режим). */
    val http: Int = 0,
    /** Капча: состояние из ответа hh.ru, вид (hh/recaptcha), ключ и картинка (data:URL). */
    val captchaState: String = "",
    val captchaKind: String = "",
    val captchaKey: String = "",
    val image: String = "",
    /** Вакансия, к которой относится итог (прямой режим). */
    val vacancyId: String = "",
) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        fun parse(s: String): ApplyOutcome =
            runCatching { json.decodeFromString(serializer(), s) }.getOrElse { ApplyOutcome("UNKNOWN", "bad json: ${s.take(200)}") }
    }

    fun toStatus(): ApplyStatus = when (status) {
        "SENT" -> ApplyStatus.SENT
        "ALREADY_APPLIED" -> ApplyStatus.ALREADY_APPLIED
        "SKIPPED_TEST" -> ApplyStatus.SKIPPED_TEST
        "SKIPPED_LETTER" -> ApplyStatus.SKIPPED_LETTER
        "SKIPPED_RELOCATION" -> ApplyStatus.SKIPPED_RELOCATION
        "EXTERNAL" -> ApplyStatus.EXTERNAL
        "CAPTCHA" -> ApplyStatus.CAPTCHA
        "CANCELLED" -> ApplyStatus.CANCELLED
        "LOGIN" -> ApplyStatus.LOGIN
        else -> ApplyStatus.FAILED
    }
}
