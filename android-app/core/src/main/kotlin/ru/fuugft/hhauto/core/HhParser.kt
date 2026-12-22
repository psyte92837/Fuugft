package ru.fuugft.hhauto.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime

/**
 * Разбор встроенного состояния страниц hh.ru (`<template id="HH-Lux-InitialState">`).
 * Структура проверена на реальных страницах в декабре 2026; разбор терпим к отсутствующим ключам.
 */
object HhParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** JS для WebView.evaluateJavascript: возвращает содержимое шаблона состояния или null. */
    const val EXTRACT_STATE_JS =
        "(function(){var t=document.querySelector('#HH-Lux-InitialState');return t?t.innerHTML:null})()"

    fun parseState(raw: String): JsonObject? = runCatching {
        json.parseToJsonElement(raw.trim()) as? JsonObject
    }.getOrNull()

    private val stateRe = Regex("<template[^>]*id=\"HH-Lux-InitialState\"[^>]*>")
    private val entityRe = Regex("&(?:#(\\d+)|#x([0-9a-fA-F]+)|(amp|lt|gt|quot|apos|nbsp));")

    /** Состояние из исходного HTML (без браузера): там JSON лежит с HTML-экранированием, снимаем его за один проход. */
    fun stateFromHtml(html: String): String? {
        val m = stateRe.find(html) ?: return null
        val end = html.indexOf("</template>", m.range.last)
        if (end < 0) return null
        return entityRe.replace(html.substring(m.range.last + 1, end)) { e ->
            val (dec, hex, name) = e.destructured
            val code = dec.toIntOrNull() ?: hex.toIntOrNull(16)
            Regex.escapeReplacement(if (code != null) String(Character.toChars(code)) else entities["&$name;"] ?: "&")
        }.let { it }
    }

    data class SearchPage(val total: Int?, val vacancies: List<Vacancy>)

    fun parseSearch(raw: String, now: Long = System.currentTimeMillis() / 1000): SearchPage? {
        val state = parseState(raw) ?: return null
        val result = state.obj("vacancySearchResult") ?: return null
        val list = (result["vacancies"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let { parseSerpItem(it, now) }
        }
        return SearchPage(result.int("totalResults"), list)
    }

    private fun parseSerpItem(v: JsonObject, now: Long): Vacancy? {
        val id = v.str("vacancyId") ?: return null
        val company = v.obj("company")
        val comp = v.obj("compensation")
        val formats = (v["workFormats"] as? JsonArray).orEmpty().flatMap { f ->
            when (f) {
                is JsonObject -> (f["workFormatsElement"] as? JsonArray).orEmpty().mapNotNull { it.prim() }
                else -> listOfNotNull(f.prim())
            }
        }
        val published = v.obj("publicationTime")?.let { pt ->
            pt.long("@timestamp") ?: pt.str("$")?.let(::isoToEpoch)
        }
        return Vacancy(
            id = id,
            name = unescape(v.str("name").orEmpty()),
            company = unescape(company?.str("visibleName") ?: company?.str("name").orEmpty()),
            companyId = company?.str("id"),
            area = v.obj("area")?.str("name").orEmpty(),
            salaryFrom = comp?.long("from"),
            salaryTo = comp?.long("to"),
            currency = comp?.str("currencyCode"),
            salaryGross = comp?.bool("gross"),
            experience = v.str("workExperience"),
            workFormats = formats,
            publishedAt = published,
            totalResponses = v.int("totalResponsesCount"),
            userTestPresent = v.bool("userTestPresent") ?: false,
            letterRequired = v.bool("@responseLetterRequired") ?: false,
            fetchedAt = now,
        )
    }

    /** Страница вакансии: дополняет вакансию описанием, навыками и свежим числом откликов. */
    fun parseVacancyPage(raw: String, base: Vacancy? = null, now: Long = System.currentTimeMillis() / 1000): Vacancy? {
        val state = parseState(raw) ?: return null
        val full = state.obj("vacancyView")?.obj("vacancyFull") ?: return null
        val v = full.obj("vacancy") ?: return null
        val id = v.str("vacancyId") ?: base?.id ?: return null
        val comp = v.obj("compensation")
        val extra = full.obj("extraVacancyFields")
        val formats = (v["workFormats"] as? JsonArray).orEmpty().mapNotNull { it.prim() }
        val skills = (v["keySkills"] as? JsonArray).orEmpty().mapNotNull { el ->
            el.prim() ?: (el as? JsonObject)?.str("name")
        }
        val b = base ?: Vacancy(id = id, name = "")
        return b.copy(
            id = id,
            name = v.str("name") ?: b.name,
            company = v.obj("company")?.str("visibleName") ?: v.obj("company")?.str("name") ?: b.company,
            area = v.obj("area")?.str("name") ?: b.area,
            salaryFrom = comp?.long("from") ?: b.salaryFrom,
            salaryTo = comp?.long("to") ?: b.salaryTo,
            currency = comp?.str("currencyCode") ?: b.currency,
            salaryGross = comp?.bool("gross") ?: b.salaryGross,
            experience = v.str("workExperience") ?: b.experience,
            workFormats = formats.ifEmpty { b.workFormats },
            publishedAt = v.str("publicationTimeIso")?.let(::isoToEpoch) ?: b.publishedAt,
            totalResponses = extra?.int("totalResponsesCount") ?: b.totalResponses,
            description = v.str("description")?.let(::htmlToText) ?: b.description,
            keySkills = skills.ifEmpty { b.keySkills },
            fetchedAt = now,
        )
    }

    fun isoToEpoch(s: String): Long? = runCatching { OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()

    private val entities = mapOf(
        "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'", "&nbsp;" to " ",
    )

    private fun unescape(s: String): String {
        var r = s
        entities.forEach { (k, v) -> r = r.replace(k, v) }
        r = Regex("&#(\\d+);").replace(r) { m -> m.groupValues[1].toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value }
        return r.replace("&amp;", "&")
    }

    /** Описание вакансии приходит экранированным HTML: снимаем экранирование и теги. */
    fun htmlToText(html: String): String {
        var s = html
        if (s.contains("&lt;")) s = unescape(s)
        s = s.replace(Regex("(?i)<\\s*br\\s*/?>"), "\n")
            .replace(Regex("(?i)</\\s*(p|li|div|h[1-6]|ul|ol)\\s*>"), "\n")
            .replace(Regex("(?i)<\\s*li[^>]*>"), "• ")
            .replace(Regex("<[^>]+>"), "")
        s = unescape(s)
        return s.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    // --- helpers ---
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonElement.prim(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
