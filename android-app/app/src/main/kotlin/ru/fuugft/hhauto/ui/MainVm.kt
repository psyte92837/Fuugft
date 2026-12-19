package ru.fuugft.hhauto.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private var job: Job? = null

    fun toast(s: String?) { _message.value = s }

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

    private fun launchBusy(label: String, block: suspend (progress: (String) -> Unit) -> Unit) {
        if (job?.isActive == true) { toast("Уже выполняется: ${_busy.value}"); return }
        job = viewModelScope.launch {
            _busy.value = label
            try {
                block { _busy.value = it }
            } catch (e: StopException) {
                toast(e.message); repo.log("Стоп: ${e.message}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                toast("Остановлено")
            } catch (e: Exception) {
                toast("Ошибка: ${e.message}"); repo.log("Ошибка: $e")
            } finally {
                _busy.value = null
            }
        }
    }

    fun cancelBusy() { job?.cancel() }

    fun collectAll() = launchBusy("Сбор вакансий") { progress ->
        val profiles = data.value.profiles.filter { it.enabled }
        if (profiles.isEmpty()) throw StopException("Добавьте поисковый профиль во вкладке «Профили»")
        var evaluated = 0
        for (p in profiles) {
            val found = app.pipeline.collect(p, progress)
            evaluated += app.pipeline.evaluateNew(p, found, progress)
        }
        toast("Готово: оценено $evaluated, в очереди ${queue(data.value).size}")
    }

    fun importResumes() = launchBusy("Загрузка резюме") { progress ->
        val n = app.pipeline.importResumes(progress)
        toast("Загружено резюме: $n")
    }

    fun generateLetter(v: Vacancy, e: Evaluation?) = launchBusy("Письмо") {
        app.pipeline.letter(v, e)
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

    fun checkKey(onResult: (String) -> Unit) = launchBusy("Проверка ключа") {
        val s = data.value.settings.llm
        val client = LlmFactory.create(s, repo.apiKey(s.provider.name))
        try {
            val models = client.listModels()
            val chosen = if (s.provider == ProviderType.GEMINI && s.model.isBlank()) GeminiClient.pickDefaultModel(models) else s.model
            onResult("Ключ работает. Моделей: ${models.size}. Будет использована: ${chosen.ifBlank { "—" }}\n" + models.take(30).joinToString("\n"))
        } catch (e: LlmException) {
            onResult("Ошибка: ${e.message}")
        }
    }
}
