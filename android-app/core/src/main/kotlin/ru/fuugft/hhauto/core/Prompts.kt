package ru.fuugft.hhauto.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

object Prompts {
    const val SCORE_SYSTEM = """Ты — опытный IT-рекрутер. Оцени, насколько кандидат (резюме) подходит под вакансию hh.ru.
Оценивай честно: опыт, стек, грейд, формат работы, зарплатные ожидания. Не придумывай фактов, которых нет в резюме.
score: 0–100 (70+ — стоит откликаться). verdict: apply | maybe | skip.
matched_skills — совпавшие требования, missing_skills — важные требования вакансии, которых нет в резюме,
red_flags — настораживающее в вакансии (серая зарплата, «многозадачность» на 3 роли, нереальные требования и т.п.).
reason — 1–2 предложения по-русски. Ответь только JSON."""

    /** JSON-схема ответа оценки (формат OpenAPI-подмножества, который понимает Gemini responseSchema). */
    const val SCORE_SCHEMA = """{
  "type": "OBJECT",
  "properties": {
    "score": {"type": "INTEGER"},
    "verdict": {"type": "STRING", "enum": ["apply", "maybe", "skip"]},
    "matched_skills": {"type": "ARRAY", "items": {"type": "STRING"}},
    "missing_skills": {"type": "ARRAY", "items": {"type": "STRING"}},
    "red_flags": {"type": "ARRAY", "items": {"type": "STRING"}},
    "reason": {"type": "STRING"}
  },
  "required": ["score", "verdict", "matched_skills", "missing_skills", "red_flags", "reason"]
}"""

    const val LETTER_SYSTEM_DEFAULT = """Ты пишешь сопроводительное письмо к отклику на hh.ru от имени кандидата.
Правила:
- по-русски, 600–900 знаков, обычный текст без markdown, без смайлов;
- приветствие, затем 2–3 конкретных совпадения опыта кандидата с требованиями вакансии;
- используй ТОЛЬКО факты из резюме и раздела «Факты о себе»; ничего не выдумывай (компании, годы, проекты, цифры);
- упомяни компанию и название вакансии;
- без шаблонных фраз вроде «я коммуникабельный и стрессоустойчивый»;
- в конце — готовность обсудить детали. Без подписи с контактами.
Ответь только текстом письма."""

    fun vacancyBlock(v: Vacancy, maxDesc: Int = 6000): String = buildString {
        appendLine("Вакансия: ${v.name}")
        appendLine("Компания: ${v.company}")
        if (v.area.isNotBlank()) appendLine("Регион: ${v.area}")
        appendLine("Формат: ${v.workFormats.joinToString().ifBlank { "не указан" }}")
        appendLine("Опыт: ${experienceRu(v.experience)}")
        appendLine("Зарплата: ${salaryText(v)}")
        v.totalResponses?.let { appendLine("Уже откликов: $it") }
        if (v.keySkills.isNotEmpty()) appendLine("Ключевые навыки: ${v.keySkills.joinToString()}")
        v.description?.let { appendLine("Описание:\n${it.take(maxDesc)}") }
    }

    fun scoreUser(v: Vacancy, resume: Resume, facts: String): String = buildString {
        appendLine("=== РЕЗЮМЕ: ${resume.title} ===")
        appendLine(resume.text.take(8000))
        if (facts.isNotBlank()) appendLine("Факты о себе: $facts")
        appendLine()
        appendLine("=== ВАКАНСИЯ ===")
        append(vacancyBlock(v))
    }

    fun letterUser(v: Vacancy, resume: Resume, facts: String, eval: Evaluation?): String = buildString {
        appendLine("=== РЕЗЮМЕ: ${resume.title} ===")
        appendLine(resume.text.take(8000))
        if (facts.isNotBlank()) appendLine("Факты о себе: $facts")
        eval?.let { appendLine("Совпавшие требования (по оценке): ${it.matchedSkills.joinToString()}") }
        appendLine()
        appendLine("=== ВАКАНСИЯ ===")
        append(vacancyBlock(v, 4000))
    }

    fun experienceRu(e: String?) = when (e) {
        "noExperience" -> "без опыта"
        "between1And3" -> "1–3 года"
        "between3And6" -> "3–6 лет"
        "moreThan6" -> "более 6 лет"
        null -> "не указан"
        else -> e
    }

    fun salaryText(v: Vacancy): String {
        if (v.salaryFrom == null && v.salaryTo == null) return "не указана"
        val cur = when (v.currency) { null, "RUR", "RUB" -> "₽"; else -> v.currency }
        val range = listOfNotNull(v.salaryFrom?.let { "от $it" }, v.salaryTo?.let { "до $it" }).joinToString(" ")
        val tax = when (v.salaryGross) { true -> " до вычета налогов"; false -> " на руки"; null -> "" }
        return "$range $cur$tax"
    }

    private val lenient = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Разбор ответа оценки. Терпит ```json-обёртку и текст вокруг JSON. null — ответ не разобран. */
    fun parseEvaluation(text: String, vacancyId: String, resumeHash: String, now: Long): Evaluation? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { lenient.parseToJsonElement(text.substring(start, end + 1)) as? JsonObject }.getOrNull()
            ?: return null
        val score = (obj["score"] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
            ?: return null
        fun list(k: String) = (obj[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val verdict = (obj["verdict"] as? JsonPrimitive)?.contentOrNull?.lowercase()
            ?.takeIf { it in setOf("apply", "maybe", "skip") }
            ?: if (score >= 70) "apply" else if (score >= 50) "maybe" else "skip"
        return Evaluation(
            vacancyId = vacancyId,
            resumeHash = resumeHash,
            score = score.coerceIn(0, 100),
            verdict = verdict,
            matchedSkills = list("matched_skills"),
            missingSkills = list("missing_skills"),
            redFlags = list("red_flags"),
            reason = (obj["reason"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            createdAt = now,
        )
    }
}
