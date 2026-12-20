package ru.fuugft.hhauto.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.data.StopException

/**
 * Длительные задачи (сбор, оценка, письма, загрузка резюме) живут на уровне приложения,
 * а не экрана: на время работы запускается foreground-служба с уведомлением, поэтому
 * задача продолжается, если свернуть приложение или выключить экран.
 */
class Jobs(private val app: App) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _busy = MutableStateFlow<String?>(null)
    val busy: StateFlow<String?> = _busy
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    /** Итог последней фоновой задачи — для финального уведомления. */
    @Volatile var lastResult: String? = null
        private set

    fun toast(s: String?) { _message.value = s }

    fun isRunning() = job?.isActive == true

    fun launch(label: String, background: Boolean = true, block: suspend (progress: (String) -> Unit) -> String?) {
        if (isRunning()) { toast("Уже выполняется: ${_busy.value}"); return }
        lastResult = null
        _busy.value = label
        if (background) HhWorkService.start(app)
        app.repo.log("Старт: $label")
        ru.fuugft.hhauto.data.FileLog.w("JOB", "старт: $label (фон: $background; аккаунт «${app.profiles.state.value.active.name}»)")
        job = scope.launch {
            try {
                val res = block { p -> _busy.value = p }
                lastResult = res ?: "$label — готово"
                ru.fuugft.hhauto.data.FileLog.w("JOB", "готово: $label — $lastResult")
                res?.let { toast(it) }
            } catch (e: StopException) {
                lastResult = "Стоп: ${e.message}"
                if (!e.quiet) toast(e.message); app.repo.log("Стоп: ${e.message}")
            } catch (e: CancellationException) {
                lastResult = "Остановлено"
                app.repo.log("Остановлено: $label")
            } catch (e: Exception) {
                ru.fuugft.hhauto.data.FileLog.w("JOB", "исключение в $label: ${android.util.Log.getStackTraceString(e)}")
                lastResult = "Ошибка: ${e.message}"
                toast("Ошибка: ${e.message}"); app.repo.log("Ошибка: $e")
            } finally {
                _busy.value = null
            }
        }
    }

    fun cancel() { job?.cancel() }
}
