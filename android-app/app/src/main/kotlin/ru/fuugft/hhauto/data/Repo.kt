package ru.fuugft.hhauto.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ru.fuugft.hhauto.core.Application
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.Evaluation
import ru.fuugft.hhauto.core.Limits
import ru.fuugft.hhauto.core.Resume
import ru.fuugft.hhauto.core.SearchProfile
import ru.fuugft.hhauto.core.Vacancy
import ru.fuugft.hhauto.core.llm.LlmSettings
import ru.fuugft.hhauto.core.Prompts
import java.io.File

@Serializable
data class Settings(
    val llm: LlmSettings = LlmSettings(),
    val facts: String = "",
    val letterPrompt: String = Prompts.LETTER_SYSTEM_DEFAULT,
    val writeLetterWhenOptional: Boolean = true,
    val autoEnabled: Boolean = false,
    val dailyLimit: Int = Limits.DEFAULT_DAILY,
    val pauseMinSec: Int = 60,
    val pauseMaxSec: Int = 180,
    val quietFrom: Int = 23,
    val quietTo: Int = 8,
    val relocationConfirm: Boolean = false,
    val maxEvaluatePerRun: Int = 30,
    /** Пусто — используются селекторы из assets/hh_selectors.json. */
    val selectorsOverride: String = "",
    /** Вход в hh.ru подтверждён на экране «Аккаунт». */
    val hhLoggedIn: Boolean = false,
)

@Serializable
data class AppData(
    val resumes: List<Resume> = emptyList(),
    val profiles: List<SearchProfile> = emptyList(),
    val vacancies: Map<String, Vacancy> = emptyMap(),
    /** Лучшая оценка по вакансии (по всем резюме). */
    val evaluations: Map<String, Evaluation> = emptyMap(),
    val letters: Map<String, String> = emptyMap(),
    val applications: List<Application> = emptyList(),
    val settings: Settings = Settings(),
    /** Токены ИИ по дням: "2026-12-19" → сумма. */
    val tokensByDay: Map<String, Int> = emptyMap(),
    val log: List<String> = emptyList(),
) {
    /** Последний статус по вакансии. */
    fun lastStatus(): Map<String, ApplyStatus> =
        applications.groupBy { it.vacancyId }.mapValues { (_, l) -> l.maxBy { it.at }.status }

    fun handledIds(): Set<String> = lastStatus().filterValues { it != ApplyStatus.QUEUED }.keys
}

/** Хранилище: один JSON-файл во внутренней памяти + ключи ИИ в EncryptedSharedPreferences. */
class Repo(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "hh_auto_data.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _data = MutableStateFlow(load())
    val data: StateFlow<AppData> = _data

    init {
        @OptIn(FlowPreview::class)
        scope.launch { _data.drop(1).debounce(500).collect { save(it) } }
    }

    private fun load(): AppData = runCatching {
        if (file.exists()) json.decodeFromString(AppData.serializer(), file.readText()) else AppData()
    }.getOrElse { AppData() }

    @Synchronized
    private fun save(d: AppData) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(AppData.serializer(), d))
        tmp.renameTo(file)
    }

    fun update(f: (AppData) -> AppData) = _data.update(f)

    fun log(msg: String) {
        val line = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + msg
        update { it.copy(log = (it.log + line).takeLast(400)) }
    }

    fun addApplication(a: Application) = update { it.copy(applications = (it.applications + a).takeLast(5000)) }

    fun upsertVacancies(list: List<Vacancy>) = update { d ->
        val m = d.vacancies.toMutableMap()
        list.forEach { v -> m[v.id] = m[v.id]?.let { old -> v.copy(description = v.description ?: old.description, keySkills = v.keySkills.ifEmpty { old.keySkills }) } ?: v }
        // Держим не больше 4000 последних вакансий.
        val trimmed = if (m.size > 4000) m.values.sortedByDescending { it.fetchedAt }.take(4000).associateBy { it.id } else m
        d.copy(vacancies = trimmed)
    }

    fun addTokens(n: Int) {
        val day = java.time.LocalDate.now().toString()
        update { it.copy(tokensByDay = (it.tokensByDay + (day to ((it.tokensByDay[day] ?: 0) + n))).toList().takeLast(60).toMap()) }
    }

    fun tokensToday(): Int = data.value.tokensByDay[java.time.LocalDate.now().toString()] ?: 0

    fun selectorsJson(): String = data.value.settings.selectorsOverride.ifBlank {
        context.assets.open("hh_selectors.json").bufferedReader().use { it.readText() }
    }

    fun applyScript(): String = context.assets.open("hh_apply.js").bufferedReader().use { it.readText() }

    fun exportCsv(): File {
        val d = data.value
        val f = File(context.cacheDir, "hh_applications.csv")
        f.bufferedWriter().use { w ->
            w.write("time,vacancy_id,url,title,company,resume,status,mode,score,reason,letter\n")
            d.applications.forEach { a ->
                val v = d.vacancies[a.vacancyId]
                fun q(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"").replace("\n", " ") + "\""
                w.write(listOf(
                    java.time.Instant.ofEpochSecond(a.at).toString(), a.vacancyId, "https://hh.ru/vacancy/${a.vacancyId}",
                    q(v?.name), q(v?.company), a.resumeHash ?: "", a.status.name, a.mode?.name ?: "", a.score?.toString() ?: "",
                    q(a.reason), q(a.letter),
                ).joinToString(",") + "\n")
            }
        }
        return f
    }

    fun clearAll() {
        update { AppData(settings = it.settings) }
    }

    // --- ключи ИИ ---
    private val secrets: SharedPreferences by lazy {
        val alias = MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC)
        EncryptedSharedPreferences.create(
            "hh_auto_secrets", alias, context,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun apiKey(provider: String): String = secrets.getString("key_$provider", "").orEmpty()
    fun setApiKey(provider: String, key: String) = secrets.edit().putString("key_$provider", key.trim()).apply()
}
