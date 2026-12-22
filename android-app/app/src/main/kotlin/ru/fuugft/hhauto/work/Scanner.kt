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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.BuildConfig
import ru.fuugft.hhauto.R
import ru.fuugft.hhauto.core.HhHttp
import ru.fuugft.hhauto.core.ScanEngine
import ru.fuugft.hhauto.core.ScanFilter
import ru.fuugft.hhauto.core.ScanItem
import ru.fuugft.hhauto.core.ScanSettings
import ru.fuugft.hhauto.data.FileLog
import ru.fuugft.hhauto.data.Item
import ru.fuugft.hhauto.ui.MainActivity
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Сканер вакансий: ручной и плановый запуск через WorkManager, отправка найденных в отклики. */
object Scanner {
    private const val WORK_NOW = "scan-now"
    private const val WORK_PERIODIC = "scan-periodic"
    const val CHANNEL = "scan"
    private const val NOTIFY_PROGRESS = 2001
    private const val NOTIFY_DONE = 2002

    private val mutex = Mutex()
    /** Обычный HTTP не дал выдачу (например, hh.ru принял его за VPN) — до перезапуска приложения читаем встроенным браузером. */
    @Volatile private var preferBrowser = false
    /** hh.ru показал предупреждение о VPN: ждём, пока пользователь сам нажмёт «Я не использую VPN» и перезапустит сканер. */
    val vpnPending = MutableStateFlow(false)
    @Volatile private var vpnUrl: String? = null
    private val _progress = MutableStateFlow<String?>(null)
    /** Текст прогресса, пока идёт сканирование. */
    val progress: StateFlow<String?> = _progress

    fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Сканер вакансий", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private val net = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun scanNow(ctx: Context) {
        if (_progress.value != null) return
        _progress.value = "Запуск…"
        WorkManager.getInstance(ctx).enqueueUniqueWork(
            WORK_NOW, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ScanWorker>().setConstraints(net).setInputData(workDataOf("scheduled" to false)).build(),
        )
    }

    @Volatile private var running: kotlinx.coroutines.Job? = null
    @Volatile private var http: HhHttp? = null

    /** Остановить любое идущее сканирование (ручное или по расписанию); расписание при этом остаётся. */
    fun stop(ctx: Context) {
        FileLog.w("SCAN", "стоп по кнопке")
        http?.abort()
        running?.cancel()
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK_NOW)
        _progress.value = null
    }

    /** Поставить или снять расписание по настройкам. */
    fun reschedule(ctx: Context, s: ScanSettings) {
        val wm = WorkManager.getInstance(ctx)
        if (!s.scheduleOn) {
            wm.cancelUniqueWork(WORK_PERIODIC)
            FileLog.w("SCAN", "расписание выключено")
            return
        }
        val hours = s.intervalHours.coerceIn(1, 24).toLong()
        val delayMin = if (hours >= 24) minutesUntil(s.dailyMinute) else 1L
        val req = PeriodicWorkRequestBuilder<ScanWorker>(hours, TimeUnit.HOURS)
            .setConstraints(net)
            .setInitialDelay(delayMin, TimeUnit.MINUTES)
            .setInputData(workDataOf("scheduled" to true))
            .build()
        wm.enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, req)
        FileLog.w("SCAN", "расписание: каждые $hours ч, первый запуск через $delayMin мин")
    }

    fun minutesUntil(minuteOfDay: Int): Long {
        val c = Calendar.getInstance()
        val nowMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val d = (minuteOfDay - nowMin + 1440) % 1440
        return if (d == 0) 1440L else d.toLong()
    }

    fun scheduleText(s: ScanSettings): String = when {
        !s.scheduleOn -> "выключено"
        s.intervalHours >= 24 -> "раз в день в %02d:%02d".format(s.dailyMinute / 60, s.dailyMinute % 60)
        else -> "каждые ${s.intervalHours} ч"
    }

    /**
     * Само сканирование. Обычные HTTP-запросы к публичной выдаче hh.ru, без входа в аккаунт,
     * с паузой 2–4 с между страницами. Капча или 403 — остановка, расписание выключается.
     */
    suspend fun run(app: App, scheduled: Boolean, report: suspend (String) -> Unit, outOfTime: () -> Boolean): String {
        if (!mutex.tryLock()) return "Сканирование уже идёт"
        running = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        try {
            val store = app.scan
            val d0 = store.data.value
            val s = d0.settings
            val spec = store.spec(s.specId)
            val roles = (if (s.roleIds.isEmpty()) spec?.roles?.map { it.id } else s.roleIds.toList()).orEmpty()
            if (roles.isEmpty()) return "Не выбрана специализация"
            val label = spec?.name ?: s.specId
            val started = System.currentTimeMillis() / 1000
            FileLog.w("SCAN", "старт (${if (scheduled) "по расписанию" else "вручную"}): $label, профессий ${roles.size}; ${ScanFilter.describe(s)}; до ${s.maxFound}")
            val http = HhHttp("HHOtkliki/${BuildConfig.VERSION_NAME} (Android; vacancy scanner)").also { this.http = it }
            // Сначала обычный HTTP. Если hh.ru вернул страницу без выдачи (например, проверку браузера),
            // дальше читаем выдачу встроенным браузером приложения — так же, как её открывает пользователь.
            var viaBrowser = preferBrowser || s.readVia == ru.fuugft.hhauto.core.ReadVia.BROWSER
            FileLog.w("SCAN", if (viaBrowser) "чтение выдачи: встроенный браузер" else "чтение выдачи: HTTP (при неудаче — браузер)")
            val engine = ScanEngine(
                fetch = { url ->
                    if (!viaBrowser) {
                        FileLog.w("SCAN", "GET $url")
                        val html = runCatching { httpGet(http, url) }.getOrElse { e ->
                            if (e is ru.fuugft.hhauto.core.ScanBlockedException || e is kotlinx.coroutines.CancellationException) throw e
                            FileLog.w("SCAN", "HTTP: ${e.message}. Перехожу на встроенный браузер."); ""
                        }
                        if (html == null) return@ScanEngine null
                        val ok = ru.fuugft.hhauto.core.HhParser.stateFromHtml(html)?.let { ru.fuugft.hhauto.core.HhParser.parseSearch(it) } != null
                        if (ok) return@ScanEngine html
                        if (html.isNotEmpty()) FileLog.w("SCAN", "HTTP: нет данных выдачи" + (if (ru.fuugft.hhauto.core.HhHttp.isVpnPage(html)) " (hh.ru показал «VPN мешает работе сайта»)" else "") +
                            " — ${ScanEngine.describePage(html)}. Перехожу на встроенный браузер.")
                        viaBrowser = true
                        preferBrowser = true
                    }
                    val r = app.scanLoader.load(url, ru.fuugft.hhauto.core.HhParser.EXTRACT_STATE_JS, timeoutMs = 45_000, waitMs = 8_000)
                    FileLog.w("SCAN", "браузер: ${r.finalUrl}, ${r.value?.length ?: 0} симв.")
                    if (r.finalUrl.contains("captcha")) throw ru.fuugft.hhauto.core.ScanBlockedException("hh.ru просит пройти проверку (капча)")
                    val st = r.value?.takeIf { it.isNotBlank() }
                    if (st != null && ru.fuugft.hhauto.core.HhParser.parseSearch(st) != null) return@ScanEngine st
                    val title = app.scanLoader.eval("document.title") ?: ""
                    val text = app.scanLoader.eval("(document.body&&document.body.innerText||'').replace(/\\s+/g,' ').slice(0,300)") ?: ""
                    if (ru.fuugft.hhauto.core.HhHttp.isVpnPage(text)) {
                        vpnUrl = url
                        throw ru.fuugft.hhauto.core.ScanBlockedException(VPN_MARK)
                    }
                    "<title>$title</title>$text"
                },
                pause = { delay(2000L + (0..2000).random()) },
                log = { FileLog.w("SCAN", it) },
            )
            var msg = "Сканирование: $label"
            _progress.value = msg
            report(msg)
            val partial = LinkedHashMap<String, ru.fuugft.hhauto.core.Vacancy>()
            var requests = 0
            val result = try {
                engine.scan(s, roles, started,
                    matches = { ScanFilter.reject(it, s, d0.ignored, started) == null },
                    outOfTime = outOfTime,
                    progress = { req, found -> requests = req; msg = "Сканирование: запросов $req, подходящих $found"; _progress.value = msg },
                    // Сохраняем сразу: список «Найденные» обновляется по ходу, и найденное не пропадёт при остановке.
                    onPage = { vs -> vs.forEach { partial[it.id] = it }; store.update { ScanEngine.mergeItems(it, vs, s, label, started) } },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    val took = System.currentTimeMillis() / 1000 - started
                    store.update { ScanEngine.merge(it, ScanEngine.Result(partial.values.toList(), requests, "остановлено", false), s, label, started, took, scheduled) }
                    store.flush()
                    FileLog.w("SCAN", "остановлено: сохранено найденное до остановки (${partial.size} получено)")
                }
                throw e
            }
            val took = System.currentTimeMillis() / 1000 - started
            store.update { ScanEngine.merge(it, result, s, label, started, took, scheduled) }
            store.flush()
            val run = store.data.value.runs.last()
            FileLog.w("SCAN", "итог: запросов ${run.requests}, получено ${run.scanned}, подходят ${run.matched}, новых ${run.added}, отсеяно ${run.dropped}; ${run.problem.ifBlank { "без ошибок" }}")
            if (result.blocked && result.problem.contains(VPN_MARK)) {
                vpnPending.value = true
                FileLog.w("SCAN", "предупреждение о VPN — ждём действия пользователя; расписание не трогаю")
                return "$VPN_MARK. Нажмите на уведомление: откроется эта страница во вкладке «Поиск». Если VPN не используете — нажмите на ней «Я не использую VPN» и затем «Перезапустить сканер»."
            }
            if (result.blocked) {
                store.settings { it.copy(scheduleOn = false) }
                reschedule(app, store.data.value.settings)
                return "hh.ru ограничил доступ: ${result.problem}. Сканирование остановлено, расписание выключено. Откройте hh.ru во вкладке «Поиск», при необходимости пройдите проверку, затем включите расписание снова."
            }
            return buildString {
                append("Новых: ${run.added}, подходят: ${run.matched}, получено: ${run.scanned}")
                if (run.problem.isNotBlank()) append(". ").append(run.problem)
            }
        } finally {
            running = null
            http = null
            _progress.value = null
            mutex.unlock()
        }
    }

    /**
     * HTTP-запрос в отдельном потоке с жёстким пределом: зависшее соединение Android может не прервать
     * даже disconnect() (лог 22.12 08:45 — запрос висел больше 2 минут). Ожидание отменяется сразу («Стоп», предел).
     */
    private suspend fun httpGet(http: HhHttp, url: String): String? {
        val d = kotlinx.coroutines.CompletableDeferred<String?>()
        Thread({ try { d.complete(http.get(url)) } catch (e: Throwable) { d.completeExceptionally(e) } }, "scan-http").apply { isDaemon = true }.start()
        return kotlinx.coroutines.withTimeoutOrNull(25_000) { d.await() } ?: run {
            http.abort()
            throw java.io.IOException("hh.ru не ответил за 25 с")
        }
    }

    /** Отправить вакансии в список откликов активного аккаунта (вкладка «Поиск»). Возвращает, сколько добавлено. */
    fun sendToApply(app: App, ids: Collection<String>): Int {
        val now = System.currentTimeMillis() / 1000
        val items = app.scan.data.value.items.filter { it.vacancy.id in ids }
        val letter = app.repo.data.value.settings.letterEnabled
        var added = 0
        app.repo.update { d ->
            val known = d.list.map { it.vacancy.id }.toSet()
            val fresh = items.filter { it.vacancy.id !in known }.map { Item(it.vacancy, checked = app.actions.willSkip(it.vacancy, letter) == null) }
            added = fresh.size
            d.copy(list = d.list + fresh)
        }
        app.scan.update { d -> d.copy(items = d.items.map { if (it.vacancy.id in ids && it.sentAt == 0L) it.copy(sentAt = now) else it }) }
        FileLog.w("SCAN", "в отклики: выбрано ${ids.size}, добавлено $added (аккаунт ${app.profiles.activeId})")
        return added
    }

    fun ignoreCompany(app: App, item: ScanItem) {
        val v = item.vacancy
        app.scan.update { d ->
            val c = ru.fuugft.hhauto.core.IgnoredCompany(v.companyId, v.company)
            if (d.ignored.any { it.id == c.id && it.name == c.name }) d
            else d.copy(ignored = d.ignored + c, items = d.items.filterNot { ScanFilter.isIgnored(it.vacancy, listOf(c)) })
        }
        FileLog.w("SCAN", "компания в игноре: ${v.company} (${v.companyId})")
    }

    // ---- уведомления ----
    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 2, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "SCAN").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun progressNotification(ctx: Context, text: String) = NotificationCompat.Builder(ctx, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle("Сканер вакансий").setContentText(text)
        .setOngoing(true).setOnlyAlertOnce(true).setSilent(true).setContentIntent(openApp(ctx)).build()

    fun vpnUrlForUi(): String? = vpnUrl

    const val VPN_MARK = "hh.ru пишет «VPN мешает работе сайта»"

    private fun openUrl(ctx: Context, url: String) = PendingIntent.getActivity(
        ctx, 3, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "SEARCH").putExtra(MainActivity.EXTRA_URL, url)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun notifyDone(ctx: Context, text: String) {
        val vpn = text.startsWith(VPN_MARK)
        val url = vpnUrl
        if (vpn && url != null) {
            runCatching {
                NotificationManagerCompat.from(ctx).notify(NOTIFY_DONE, NotificationCompat.Builder(ctx, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat).setContentTitle("Сканер: предупреждение hh.ru о VPN").setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(openUrl(ctx, url)).build())
            }
            return
        }
        runCatching {
            NotificationManagerCompat.from(ctx).notify(NOTIFY_DONE, NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat).setContentTitle("Сканер вакансий").setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(openApp(ctx)).build())
        }
    }

    fun foregroundInfo(ctx: Context, text: String) =
        if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFY_PROGRESS, progressNotification(ctx, text), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIFY_PROGRESS, progressNotification(ctx, text))
}

class ScanWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        val scheduled = inputData.getBoolean("scheduled", false)
        val started = System.currentTimeMillis()
        // Уведомление с прогрессом снимает 10-минутный предел фоновой работы. Из фона Android 12+ может не разрешить — тогда без него.
        val fg = runCatching { setForeground(Scanner.foregroundInfo(app, "Сканирование…")); true }
            .onFailure { FileLog.w("SCAN", "без уведомления-прогресса: $it") }.getOrDefault(false)
        val result = runCatching {
            Scanner.run(app, scheduled,
                report = { if (fg) runCatching { setForeground(Scanner.foregroundInfo(app, it)) } },
                outOfTime = { !fg && System.currentTimeMillis() - started > 8 * 60_000 },
            )
        }.getOrElse { e ->
            if (e is kotlinx.coroutines.CancellationException) { FileLog.w("SCAN", "остановлено"); throw e }
            FileLog.w("SCAN", "ошибка: $e"); "Ошибка сканирования: ${e.message ?: e}"
        }
        val s = app.scan.data.value
        val added = s.runs.lastOrNull()?.takeIf { it.at * 1000 >= started - 1000 }?.added ?: 0
        if (!scheduled || added > 0 && s.settings.notifyNew || result.contains("ограничил") || result.startsWith("Ошибка") || result.startsWith(Scanner.VPN_MARK)) {
            Scanner.notifyDone(app, result)
        }
        if (!scheduled && result.startsWith(Scanner.VPN_MARK)) Scanner.vpnUrlForUi()?.let { app.openUrl.value = it; app.openTab.value = "SEARCH" }
        app.jobs.toast(if (scheduled) null else result)
        return Result.success()
    }
}
