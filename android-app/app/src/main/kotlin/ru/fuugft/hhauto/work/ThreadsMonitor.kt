package ru.fuugft.hhauto.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.R
import ru.fuugft.hhauto.core.ThreadsLogic
import ru.fuugft.hhauto.core.ThreadsPost
import ru.fuugft.hhauto.core.ThreadsRun
import ru.fuugft.hhauto.core.ThreadsSettings
import ru.fuugft.hhauto.data.FileLog
import ru.fuugft.hhauto.ui.MainActivity
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/**
 * Мониторинг упоминаний вакансий в Threads: встроенный браузер (с вашим входом в Threads) открывает
 * поиск по каждому запросу, прокручивает выдачу и читает посты со страницы. Ничего не нажимает и не публикует.
 */
object ThreadsMonitor {
    private const val WORK_NOW = "threads-now"
    private const val WORK_PERIODIC = "threads-periodic"
    const val CHANNEL = "threads"
    private const val NOTIFY_PROGRESS = 3001
    private const val NOTIFY_DONE = 3002
    const val LOGIN_URL = "https://www.threads.com/login"
    const val LOGIN_MARK = "Threads просит войти"

    private val mutex = Mutex()
    private val _progress = MutableStateFlow<String?>(null)
    val progress: StateFlow<String?> = _progress
    @Volatile private var running: kotlinx.coroutines.Job? = null
    private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private val json = Json { ignoreUnknownKeys = true }

    fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Threads: упоминания вакансий", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun scanNow(ctx: Context) {
        if (_progress.value != null) return
        _progress.value = "Запуск…"
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK_NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ThreadsWorker>().setConstraints(net).setInputData(workDataOf("scheduled" to false)).build())
    }

    fun stop(ctx: Context) {
        FileLog.w("THREADS", "стоп по кнопке")
        running?.cancel()
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NOW)
        _progress.value = null
    }

    fun reschedule(ctx: Context, s: ThreadsSettings) {
        val wm = WorkManager.getInstance(ctx)
        if (!s.scheduleOn) { wm.cancelUniqueWork(WORK_PERIODIC); FileLog.w("THREADS", "расписание выключено"); return }
        val hours = s.intervalHours.coerceIn(1, 24).toLong()
        val delayMin = if (hours >= 24) Scanner.minutesUntil(s.dailyMinute) else 1L
        wm.enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            PeriodicWorkRequestBuilder<ThreadsWorker>(hours, TimeUnit.HOURS).setConstraints(net)
                .setInitialDelay(delayMin, TimeUnit.MINUTES).setInputData(workDataOf("scheduled" to true)).build())
        FileLog.w("THREADS", "расписание: каждые $hours ч, первый запуск через $delayMin мин")
    }

    fun scheduleText(s: ThreadsSettings): String = when {
        !s.scheduleOn -> "выключено"
        s.intervalHours >= 24 -> "раз в день в %02d:%02d".format(s.dailyMinute / 60, s.dailyMinute % 60)
        else -> "каждые ${s.intervalHours} ч"
    }

    private fun parseTime(s: String): Long = runCatching { java.time.Instant.parse(s).epochSecond }.getOrDefault(0L)

    private fun parse(raw: String?, q: String): Pair<List<ThreadsPost>, JsonObject?> {
        val o = runCatching { json.parseToJsonElement(raw ?: "").jsonObject }.getOrNull() ?: return emptyList<ThreadsPost>() to null
        val posts = o["posts"]?.jsonArray?.mapNotNull { e ->
            val p = e.jsonObject
            val id = p["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val user = p["user"]?.jsonPrimitive?.contentOrNull.orEmpty()
            ThreadsPost(id, user, "https://www.threads.com/@$user/post/$id",
                ThreadsLogic.cleanText(p["text"]?.jsonPrimitive?.contentOrNull.orEmpty(), user),
                parseTime(p["time"]?.jsonPrimitive?.contentOrNull.orEmpty()), q)
        }.orEmpty()
        return posts to o
    }

    suspend fun run(app: App, scheduled: Boolean, report: suspend (String) -> Unit): String {
        if (!mutex.tryLock()) return "Мониторинг Threads уже идёт"
        running = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        val started = System.currentTimeMillis()
        val s = app.threads.data.value.settings
        val qs = ThreadsLogic.queries(s)
        var seen = 0; var matched = 0; var added = 0; var problem = ""
        val loader = app.threadsLoader
        val extract = app.assets.open("threads_extract.js").bufferedReader().use { it.readText() }
        fun now() = System.currentTimeMillis() / 1000
        suspend fun progress(t: String) { _progress.value = t; report(t) }
        try {
            if (qs.isEmpty()) return "Не заданы запросы для Threads"
            FileLog.w("THREADS", "старт (${if (scheduled) "по расписанию" else "вручную"}): ${qs.size} запросов, прокруток ${s.scrolls}")
            for ((qi, q) in qs.withIndex()) {
                progress("Threads: «$q» (${qi + 1}/${qs.size}) · новых $added")
                val url = ThreadsLogic.searchUrl(q, s.recent)
                val first = loader.load(url, extract, timeoutMs = 40_000)
                var (posts, info) = parse(first.value, q)
                // Выдача дорисовывается скриптами: ждём до 15 с, пока появятся посты или станет ясно, что нужен вход.
                val until = System.currentTimeMillis() + 15_000
                while (posts.isEmpty() && info?.get("login")?.jsonPrimitive?.booleanOrNull != true && System.currentTimeMillis() < until) {
                    delay(1000)
                    val r = parse(loader.eval(extract), q); posts = r.first; info = r.second ?: info
                }
                if (posts.isEmpty() && info?.get("login")?.jsonPrimitive?.booleanOrNull == true) {
                    FileLog.w("THREADS", "нужен вход: ${info?.get("url")} «${info?.get("body")?.jsonPrimitive?.contentOrNull?.take(150)}»")
                    problem = "$LOGIN_MARK: войдите в Threads (кнопка «Войти в Threads») и запустите снова"
                    break
                }
                if (posts.isEmpty()) FileLog.w("THREADS", "«$q»: постов не найдено; страница ${first.finalUrl} «${info?.get("body")?.jsonPrimitive?.contentOrNull?.take(200)}» ${info?.get("error") ?: ""}")
                val all = posts.associateBy { it.id }.toMutableMap()
                repeat(s.scrolls.coerceIn(0, 30)) { n ->
                    loader.eval("window.scrollTo(0, document.body.scrollHeight); 1")
                    delay(Random.nextLong(2000, 3500))
                    parse(loader.eval(extract), q).first.forEach { all.putIfAbsent(it.id, it) }
                    progress("Threads: «$q» (${qi + 1}/${qs.size}), прокрутка ${n + 1} · постов ${all.size}")
                }
                val t = now()
                val ok = all.values.filter { ThreadsLogic.matches(it, s, t) }
                seen += all.size; matched += ok.size
                var newHere = 0
                app.threads.update { d -> ThreadsLogic.merge(d, ok, t).also { newHere = it.second }.first }
                added += newHere
                FileLog.w("THREADS", "«$q»: постов ${all.size}, подходят ${ok.size}, новых $newHere")
                if (qi < qs.lastIndex) delay(Random.nextLong(3000, 6000))
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            problem = "остановлено"; throw e
        } catch (e: Exception) {
            problem = e.message ?: e.toString(); FileLog.w("THREADS", "ошибка: $e")
        } finally {
            withContext(NonCancellable) {
                val run = ThreadsRun(now(), ((System.currentTimeMillis() - started) / 1000).toInt(), scheduled, qs.size, seen, matched, added, problem)
                app.threads.update { it.copy(runs = (it.runs + run).takeLast(300)) }
                app.threads.flush()
                FileLog.w("THREADS", "итог: постов $seen, подходят $matched, новых $added" + if (problem.isNotBlank()) "; $problem" else "")
                _progress.value = null
                running = null
                mutex.unlock()
            }
        }
        return if (problem.startsWith(LOGIN_MARK)) problem
        else "Threads: просмотрено постов $seen, подходят $matched, новых $added" + if (problem.isNotBlank()) " ($problem)" else ""
    }

    private fun openApp(ctx: Context, login: Boolean) = PendingIntent.getActivity(ctx, if (login) 31 else 30,
        Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(MainActivity.EXTRA_TAB, if (login) "SEARCH" else "THREADS").apply { if (login) putExtra(MainActivity.EXTRA_URL, LOGIN_URL) },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun notifyDone(ctx: Context, text: String) = runCatching {
        NotificationManagerCompat.from(ctx).notify(NOTIFY_DONE, NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("Threads: упоминания вакансий").setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setContentIntent(openApp(ctx, text.startsWith(LOGIN_MARK))).build())
    }

    fun foregroundInfo(ctx: Context, text: String): ForegroundInfo {
        val n = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat).setContentTitle("Threads: поиск упоминаний")
            .setContentText(text).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp(ctx, false)).build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFY_PROGRESS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(NOTIFY_PROGRESS, n)
    }
}

class ThreadsWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val scheduled = inputData.getBoolean("scheduled", false)
        val fg = runCatching { setForeground(ThreadsMonitor.foregroundInfo(app, "Запуск…")); true }
            .onFailure { FileLog.w("THREADS", "без уведомления-прогресса: $it") }.getOrDefault(false)
        val result = runCatching {
            ThreadsMonitor.run(app, scheduled, report = { if (fg) runCatching { setForeground(ThreadsMonitor.foregroundInfo(app, it)) } })
        }.getOrElse { e ->
            if (e is kotlinx.coroutines.CancellationException) throw e
            "Ошибка Threads: ${e.message ?: e}"
        }
        val d = app.threads.data.value
        val added = d.runs.lastOrNull()?.added ?: 0
        if (!scheduled || (added > 0 && d.settings.notifyNew) || result.startsWith(ThreadsMonitor.LOGIN_MARK) || result.startsWith("Ошибка")) ThreadsMonitor.notifyDone(app, result)
        app.jobs.toast(if (scheduled) null else result)
        return Result.success()
    }
}
