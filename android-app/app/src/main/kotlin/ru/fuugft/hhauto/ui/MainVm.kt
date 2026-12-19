package ru.fuugft.hhauto.ui

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.StateFlow
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.core.Application
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.Evaluation
import ru.fuugft.hhauto.core.Filters
import ru.fuugft.hhauto.core.SearchProfile
import ru.fuugft.hhauto.core.Vacancy
import ru.fuugft.hhauto.core.llm.GeminiClient
import ru.fuugft.hhauto.core.llm.LlmException
import ru.fuugft.hhauto.core.llm.LlmFactory
import ru.fuugft.hhauto.core.llm.ProviderType
import ru.fuugft.hhauto.data.AppData
import ru.fuugft.hhauto.data.StopException

data class QueueItem(val vacancy: Vacancy, val eval: Evaluation, val profile: SearchProfile?, val priority: Double)

class MainVm(val app: App) : ViewModel() {
    val repo = app.repo
    val data: StateFlow<AppData> = repo.data

    val busy: StateFlow<String?> = app.jobs.busy
    val message: StateFlow<String?> = app.jobs.message

    fun toast(s: String?) = app.jobs.toast(s)

    fun queue(d: AppData): List<QueueItem> {
        val handled = d.handledIds()
        val now = System.currentTimeMillis() / 1000
        val profiles = d.profiles.associateBy { it.id }
        return d.evaluations.values.mapNotNull { e ->
            val v = d.vacancies[e.vacancyId] ?: return@mapNotNull null
            if (v.id in handled) return@mapNotNull null
            val p = v.profileId?.let { profiles[it] }
            if (e.score < (p?.scoreThreshold ?: 70)) return@mapNotNull null
            QueueItem(v, e, p, Filters.priority(e.score, v, now))
        }.sortedByDescending { it.priority }
    }

    private fun launchBusy(label: String, background: Boolean = true, block: suspend (progress: (String) -> Unit) -> String?) =
        app.jobs.launch(label, background, block)

    fun cancelBusy() = app.jobs.cancel()

    fun collectAll() = launchBusy("Сбор вакансий") { progress ->
        val profiles = data.value.profiles.filter { it.enabled }
        if (profiles.isEmpty()) throw StopException("Добавьте поисковый профиль во вкладке «Профили»")
        var evaluated = 0
        for (p in profiles) {
            val found = app.pipeline.collect(p, progress)
            evaluated += app.pipeline.evaluateNew(p, found, progress)
        }
        "Готово: оценено $evaluated, в очереди ${queue(data.value).size}"
    }

    fun importResumes() = launchBusy("Загрузка резюме") { progress ->
        val n = app.pipeline.importResumes(progress)
        "Загружено резюме: $n"
    }

    fun generateLetter(v: Vacancy, e: Evaluation?) = launchBusy("Пишу письмо", background = false) {
        app.pipeline.letter(v, e)
        null
    }

    fun hasApiKey(): Boolean = repo.apiKey(data.value.settings.llm.provider.name).isNotBlank()

    /** Быстрый старт: профиль «удалённо» по названию первого резюме. */
    fun createProfileFromResumes() {
        val d = data.value
        val r = d.resumes.firstOrNull { it.title.isNotBlank() } ?: run { toast("Сначала загрузите резюме"); return }
        val title = r.title.substringBefore(',').substringBefore('(').trim().take(60)
        val p = SearchProfile(
            id = java.util.UUID.randomUUID().toString(), name = title, text = title,
            workFormat = "REMOTE", resumeHashes = d.resumes.map { it.hash },
        )
        repo.update { it.copy(profiles = it.profiles + p) }
        toast("Создан профиль «$title» (удалённо, порог 70). Его можно изменить во вкладке «Профили».")
    }

    fun skip(v: Vacancy, reason: String = "пропущено вручную") {
        repo.addApplication(Application(v.id, null, ApplyStatus.SKIPPED_BY_USER, reason = reason, at = System.currentTimeMillis() / 1000))
    }

    /** Список моделей провайдера — для явного выбора в настройках. */
    fun loadModels(onResult: (List<String>) -> Unit) = launchBusy("Загрузка списка моделей", background = false) {
        val s = data.value.settings.llm
        val client = LlmFactory.create(s, repo.apiKey(s.provider.name))
        try {
            val models = client.listModels().sortedWith(compareByDescending<String> { m ->
                Regex("gemini-(\\d+(?:\\.\\d+)?)").find(m)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            }.thenBy { it })
            onResult(models)
            if (models.isEmpty()) "Список моделей пуст" else null
        } catch (e: LlmException) {
            "Не удалось получить список моделей: ${e.message}"
        }
    }

    fun checkKey(onResult: (String) -> Unit) = launchBusy("Проверка ключа", background = false) {
        val s = data.value.settings.llm
        val client = LlmFactory.create(s, repo.apiKey(s.provider.name))
        try {
            val models = client.listModels()
            val chosen = if (s.provider == ProviderType.GEMINI) s.model.ifBlank { GeminiClient.DEFAULT_MODEL } else s.model
            if (s.provider == ProviderType.GEMINI && chosen !in models)
                return@launchBusy run { onResult("Ключ работает, но модели «$chosen» нет в списке доступных. Выберите модель в настройках.\n\n" + models.joinToString("\n")); null }
            onResult("Ключ работает. Моделей: ${models.size}. Будет использована: ${chosen.ifBlank { "—" }}\n" + models.take(30).joinToString("\n"))
        } catch (e: LlmException) {
            onResult("Ошибка: ${e.message}")
        }
        null
    }
}
