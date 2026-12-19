package ru.fuugft.hhauto.data

import kotlinx.coroutines.delay
import ru.fuugft.hhauto.core.Application
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.Evaluation
import ru.fuugft.hhauto.core.FilterResult
import ru.fuugft.hhauto.core.Filters
import ru.fuugft.hhauto.core.HhParser
import ru.fuugft.hhauto.core.Prompts
import ru.fuugft.hhauto.core.Resume
import ru.fuugft.hhauto.core.SearchProfile
import ru.fuugft.hhauto.core.SearchUrl
import ru.fuugft.hhauto.core.Vacancy
import ru.fuugft.hhauto.core.llm.LlmClient
import ru.fuugft.hhauto.core.llm.LlmException
import ru.fuugft.hhauto.core.llm.LlmFactory
import ru.fuugft.hhauto.core.llm.withRetry
import ru.fuugft.hhauto.web.WebLoader
import kotlin.random.Random

class StopException(message: String) : Exception(message)

/** Сбор вакансий по профилю → жёсткие фильтры → оценка ИИ → очередь. */
class Pipeline(private val repo: Repo, private val loader: WebLoader) {
    private fun now() = System.currentTimeMillis() / 1000
    private var lastLlmCall = 0L

    fun llm(): LlmClient {
        val s = repo.data.value.settings.llm
        return LlmFactory.create(s, repo.apiKey(s.provider.name))
    }

    /** Пауза между запросами к ИИ согласно лимиту «запросов в минуту». */
    private suspend fun throttle() {
        val rpm = repo.data.value.settings.llm.requestsPerMinute.coerceIn(1, 120)
        val gap = 60_000L / rpm
        val wait = lastLlmCall + gap - System.currentTimeMillis()
        if (wait > 0) delay(wait)
        lastLlmCall = System.currentTimeMillis()
    }

    private fun checkBudget() {
        val s = repo.data.value.settings.llm
        if (repo.tokensToday() >= s.dailyTokenBudget) throw StopException("Дневной бюджет токенов ИИ исчерпан")
    }

    suspend fun collect(p: SearchProfile, progress: (String) -> Unit): List<Vacancy> {
        val all = mutableListOf<Vacancy>()
        for (page in 0 until p.pages.coerceIn(1, 20)) {
            progress("${p.name}: страница ${page + 1}")
            val r = loader.load(SearchUrl.build(p, page), HhParser.EXTRACT_STATE_JS)
            if (r.isCaptcha) throw StopException("hh.ru показал проверку «я не робот». Откройте вкладку «Аккаунт» и пройдите её вручную.")
            val parsed = r.value?.let { HhParser.parseSearch(it, now(), p.id) }
                ?: throw StopException("Не удалось прочитать выдачу hh.ru (${r.finalUrl}). Возможно, изменилась разметка.")
            all += parsed.vacancies
            if (parsed.vacancies.size < 50) break
            delay(Random.nextLong(2000, 4000))
        }
        repo.upsertVacancies(all)
        repo.log("Собрано ${all.size} вакансий по профилю «${p.name}»")
        return all
    }

    suspend fun evaluateNew(p: SearchProfile, found: List<Vacancy>, progress: (String) -> Unit): Int {
        val d = repo.data.value
        val resumes = d.resumes.filter { p.resumeHashes.isEmpty() || it.hash in p.resumeHashes }.filter { it.text.isNotBlank() }
        if (resumes.isEmpty()) throw StopException("Нет резюме с текстом. Загрузите резюме во вкладке «Резюме».")
        val handled = d.handledIds() + d.evaluations.keys
        val candidates = mutableListOf<Vacancy>()
        for (v in found.distinctBy { it.id }) {
            when (val f = Filters.check(v, p, handled, now())) {
                is FilterResult.Pass -> candidates += v
                is FilterResult.Reject -> if (f.status == ApplyStatus.SKIPPED_TEST && v.id !in handled) {
                    repo.addApplication(Application(v.id, null, ApplyStatus.SKIPPED_TEST, reason = f.reason, at = now()))
                }
            }
        }
        val limit = d.settings.maxEvaluatePerRun.coerceIn(1, 200)
        val batch = candidates.sortedByDescending { it.publishedAt ?: 0 }.take(limit)
        var n = 0
        for ((i, v0) in batch.withIndex()) {
            checkBudget()
            progress("Оценка ${i + 1}/${batch.size}: ${v0.name}")
            val page = loader.load(v0.url, HhParser.EXTRACT_STATE_JS)
            if (page.isCaptcha) throw StopException("hh.ru показал проверку «я не робот». Пройдите её во вкладке «Аккаунт».")
            val v = page.value?.let { HhParser.parseVacancyPage(it, v0) } ?: v0
            repo.upsertVacancies(listOf(v))
            // Повторная проверка фильтров: в описании могли найтись исключающие слова.
            val f = Filters.check(v, p, emptySet(), now())
            if (f is FilterResult.Reject) {
                repo.addApplication(Application(v.id, null, f.status, reason = f.reason, at = now()))
                continue
            }
            val best = resumes.mapNotNull { r -> evaluate(v, r) }.maxByOrNull { it.score } ?: continue
            repo.update { it.copy(evaluations = it.evaluations + (v.id to best)) }
            n++
            delay(Random.nextLong(1500, 3500))
        }
        repo.log("Оценено $n вакансий по профилю «${p.name}»")
        return n
    }

    suspend fun evaluate(v: Vacancy, r: Resume): Evaluation? {
        val client = llm()
        val facts = repo.data.value.settings.facts
        repeat(2) { attempt ->
            throttle()
            val res = try {
                withRetry {
                    client.complete(
                        Prompts.SCORE_SYSTEM + if (attempt > 0) "\nОтветь строго одним JSON-объектом по схеме." else "",
                        Prompts.scoreUser(v, r, facts), jsonMode = true, jsonSchema = Prompts.SCORE_SCHEMA,
                    )
                }
            } catch (e: LlmException) {
                if (e.kind == LlmException.Kind.BLOCKED) { repo.log("ИИ: ${e.message} (${v.name})"); return null }
                throw StopException(e.message ?: "Ошибка ИИ")
            }
            repo.addTokens(res.inputTokens + res.outputTokens)
            Prompts.parseEvaluation(res.text, v.id, r.hash, now())?.let { return it }
        }
        repo.log("ИИ вернул некорректный JSON для «${v.name}» — пропуск")
        return null
    }

    suspend fun letter(v: Vacancy, eval: Evaluation?): String {
        val d = repo.data.value
        val r = d.resumes.firstOrNull { it.hash == eval?.resumeHash } ?: d.resumes.firstOrNull()
            ?: throw StopException("Нет резюме")
        checkBudget()
        throttle()
        val res = try {
            withRetry { llm().complete(d.settings.letterPrompt, Prompts.letterUser(v, r, d.settings.facts, eval), jsonMode = false) }
        } catch (e: LlmException) { throw StopException(e.message ?: "Ошибка ИИ") }
        repo.addTokens(res.inputTokens + res.outputTokens)
        val text = res.text.trim().removePrefix("```").removeSuffix("```").trim()
        repo.update { it.copy(letters = it.letters + (v.id to text)) }
        return text
    }

    /** Загрузка списка резюме и их текста со страниц hh.ru (нужен вход в аккаунт). */
    suspend fun importResumes(progress: (String) -> Unit): Int {
        progress("Открываю список резюме")
        val r = loader.load("https://hh.ru/applicant/resumes", WebLoader.RESUMES_JS, waitMs = 12_000)
        if (r.isLogin) throw StopException("Нет входа в hh.ru. Войдите во вкладке «Аккаунт».")
        val list = r.value?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) }.getOrNull() }
            as? kotlinx.serialization.json.JsonArray ?: throw StopException("Не удалось прочитать список резюме (${r.finalUrl})")
        val pairs = list.mapNotNull { el ->
            val o = el as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val h = (o["h"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return@mapNotNull null
            h to ((o["t"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Резюме")
        }
        repo.log("Мои резюме: ${r.finalUrl} — найдено ${pairs.size}")
        if (pairs.isEmpty()) throw StopException(
            "На странице «Мои резюме» не найдено ни одного резюме (${r.finalUrl}). " +
                "Проверьте вход во вкладке «Аккаунт» или добавьте резюме вручную во вкладке «Резюме».")
        val out = mutableListOf<Resume>()
        for ((i, pr) in pairs.withIndex()) {
            progress("Резюме ${i + 1}/${pairs.size}: ${pr.second}")
            val t = loader.load("https://hh.ru/resume/${pr.first}", WebLoader.RESUME_TEXT_JS, waitMs = 8_000)
            out += Resume(pr.first, pr.second.ifBlank { "Резюме" }, t.value.orEmpty(), now())
            delay(Random.nextLong(1500, 3000))
        }
        repo.update { d ->
            val old = d.resumes.associateBy { it.hash }
            d.copy(resumes = out.map { n -> old[n.hash]?.takeIf { it.text.isNotBlank() && n.text.isBlank() } ?: n })
        }
        repo.log("Загружено резюме: ${out.size}")
        return out.size
    }
}
