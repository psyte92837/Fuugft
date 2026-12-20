package ru.fuugft.hhauto.data

import android.content.Context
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
import ru.fuugft.hhauto.core.Resume
import ru.fuugft.hhauto.core.SearchCollect
import ru.fuugft.hhauto.core.Vacancy
import java.io.File

class StopException(message: String, val quiet: Boolean = false) : Exception(message)

@Serializable
data class Settings(
    /** Резюме, загруженные со страницы «Мои резюме». */
    val resumes: List<Resume> = emptyList(),
    /** Выбранное резюме для откликов. */
    val resumeHash: String? = null,
    val letterEnabled: Boolean = false,
    val letterText: String = "",
    val pauseMinSec: Int = 5,
    val pauseMaxSec: Int = 15,
    val days: Int = SearchCollect.DEFAULT_DAYS,
    val maxCount: Int = SearchCollect.DEFAULT_MAX,
    val relocationConfirm: Boolean = false,
    /** Сколько отмеченных вакансий обрабатывать за одно нажатие «Откликнуться». */
    val batchSize: Int = 50,
    /** Длинный перерыв: после каждых N откликов (N случайно от breakEveryMin до breakEveryMax; 0 — выкл.). */
    val breakEveryMin: Int = 10,
    val breakEveryMax: Int = 12,
    /** Длительность перерыва, минуты (случайно в диапазоне). */
    val breakMinMinutes: Int = 5,
    val breakMaxMinutes: Int = 10,
    /** Напомнить о непройденной капче через столько минут (0 — не напоминать). */
    val captchaReminderMin: Int = 63,
    /** После капчи до конца дня: паузы ×2 и перерыв каждые 5–7 откликов. */
    val gentleAfterCaptcha: Boolean = true,
    /** Фильтр по названию: слова через запятую (см. core TitleFilter). */
    val titleInclude: String = "",
    val titleExclude: String = "",
    /** Пусто — используются селекторы из assets/hh_selectors.json. */
    val selectorsOverride: String = "",
) {
    val resume: Resume? get() = resumes.firstOrNull { it.hash == resumeHash }
}

/** Строка списка найденных вакансий. status != null — уже обработана. */
@Serializable
data class Item(
    val vacancy: Vacancy,
    val checked: Boolean = true,
    val status: ApplyStatus? = null,
    val detail: String? = null,
)

/** Отклики приостановлены капчей на этой вакансии; ждём, пока пользователь пройдёт проверку. */
@Serializable
data class CaptchaPause(
    val vacancyId: String, val url: String, val title: String, val at: Long,
    /** Из ответа hh.ru — нужно, чтобы отправить отклик с ответом на капчу. */
    val state: String = "", val kind: String = "hh", val wrong: Boolean = false,
)

@Serializable
data class AppData(
    val captcha: CaptchaPause? = null,
    /** Щадящий режим действует до этого момента (мс), см. Settings.gentleAfterCaptcha. */
    val gentleUntil: Long = 0,
    val settings: Settings = Settings(),
    val list: List<Item> = emptyList(),
    val listSearchUrl: String? = null,
    val journal: List<Application> = emptyList(),
    val log: List<String> = emptyList(),
)

/** Хранилище: один JSON-файл во внутренней памяти приложения. */
class Repo(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "hh_apply_data.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _data = MutableStateFlow(load())
    val data: StateFlow<AppData> = _data

    init {
        @OptIn(FlowPreview::class)
        scope.launch { _data.drop(1).debounce(400).collect { save(it) } }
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
    fun settings(f: (Settings) -> Settings) = update { it.copy(settings = f(it.settings)) }

    fun log(msg: String) {
        FileLog.w("EVENT", msg)
        val line = java.text.SimpleDateFormat("dd.MM HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + msg
        update { it.copy(log = (it.log + line).takeLast(300)) }
    }

    fun record(a: Application) = update { d ->
        d.copy(
            journal = (d.journal + a).takeLast(5000),
            list = d.list.map { if (it.vacancy.id == a.vacancyId) it.copy(status = a.status, detail = a.detail) else it },
        )
    }

    fun selectorsJson(): String = data.value.settings.selectorsOverride.ifBlank {
        context.assets.open("hh_selectors.json").bufferedReader().use { it.readText() }
    }

    fun applyScript(): String = context.assets.open("hh_apply.js").bufferedReader().use { it.readText() }

    fun exportCsv(): File {
        val d = data.value
        val f = File(context.cacheDir, "hh_otkliki.csv")
        fun q(s: String?) = "\"" + (s ?: "").replace("\"", "\"\"").replace("\n", " ") + "\""
        f.bufferedWriter().use { w ->
            w.write("time,vacancy_id,url,title,company,status,letter,detail\n")
            d.journal.forEach { a ->
                w.write(listOf(
                    java.time.Instant.ofEpochSecond(a.at).toString(), a.vacancyId, "https://hh.ru/vacancy/${a.vacancyId}",
                    q(a.title), q(a.company), a.status.name, if (a.withLetter) "yes" else "no", q(a.detail),
                ).joinToString(",") + "\n")
            }
        }
        return f
    }
}
