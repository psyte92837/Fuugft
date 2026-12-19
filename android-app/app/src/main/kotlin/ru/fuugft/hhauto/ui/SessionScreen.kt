package ru.fuugft.hhauto.ui

import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import ru.fuugft.hhauto.BuildConfig
import ru.fuugft.hhauto.core.Application
import ru.fuugft.hhauto.core.ApplyMode
import ru.fuugft.hhauto.core.ApplyOutcome
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.Limits
import ru.fuugft.hhauto.data.StopException
import ru.fuugft.hhauto.web.ApplyController
import ru.fuugft.hhauto.web.setupForHh
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Сеанс откликов: видимый WebView, прогресс и кнопка «Стоп».
 * «Один тап» — приложение всё заполняет, «Отправить» нажимает пользователь.
 * «Авто» — только при открытом экране (экран не гаснет), с паузами и дневным лимитом.
 */
@Composable
fun SessionScreen(vm: MainVm, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val repo = vm.repo
    val settings = repo.data.value.settings
    var mode by remember { mutableStateOf(ApplyMode.ONE_TAP) }
    var running by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Готово к запуску. Проверьте режим и нажмите «Старт».") }
    var current by remember { mutableStateOf<String?>(null) }
    var stop by remember { mutableStateOf(false) }
    var skipCurrent by remember { mutableStateOf(false) }
    var waitingUser by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var processed by remember { mutableIntStateOf(0) }

    val web = remember {
        WebView(ctx).apply { setupForHh(BuildConfig.DEBUG) }
    }
    val controller = remember { ApplyController(web, repo.applyScript(), repo.selectorsJson()) }
    DisposableEffect(Unit) { onDispose { web.destroy() } }

    val view = LocalView.current
    DisposableEffect(running, mode) {
        view.keepScreenOn = running && mode == ApplyMode.AUTO
        onDispose { view.keepScreenOn = false }
    }

    fun now() = System.currentTimeMillis() / 1000
    fun sentToday(): Int {
        val start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        return repo.data.value.applications.count { it.status == ApplyStatus.SENT && it.at >= start }
    }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        stop = false
        val auto = mode == ApplyMode.AUTO
        val queue = vm.queue(repo.data.value)
        try {
            for (q in queue) {
                if (stop) break
                val s = repo.data.value.settings
                if (auto) {
                    val limit = s.dailyLimit.coerceIn(1, Limits.MAX_DAILY)
                    if (sentToday() >= limit) { status = "Дневной лимит $limit откликов достигнут"; break }
                    if (Limits.isQuietHour(LocalTime.now().hour, s.quietFrom, s.quietTo)) { status = "Тихие часы — сеанс остановлен"; break }
                }
                // Перепроверяем: вакансию могли обработать в другом месте.
                if (q.vacancy.id in repo.data.value.handledIds()) continue
                current = "${q.eval.score} · ${q.vacancy.name} — ${q.vacancy.company}"
                val v = q.vacancy
                val needLetter = v.letterRequired || s.writeLetterWhenOptional
                var letter = repo.data.value.letters[v.id]
                if (letter.isNullOrBlank() && needLetter) {
                    status = "Пишу письмо…"
                    letter = try { vm.app.pipeline.letter(v, q.eval) } catch (e: StopException) {
                        status = "ИИ: ${e.message}"; if (v.letterRequired) { stop = true; break } else null
                    }
                }
                val resume = repo.data.value.resumes.firstOrNull { it.hash == q.eval.resumeHash }
                status = if (auto) "Откликаюсь…" else "Открываю вакансию и заполняю отклик…"
                skipCurrent = false
                val o: ApplyOutcome = controller.run(
                    v.url,
                    ApplyController.Params(
                        auto = auto, resumeHash = resume?.hash, resumeTitle = resume?.title,
                        letter = letter?.takeIf { needLetter }, letterRequired = v.letterRequired,
                        relocationConfirm = s.relocationConfirm,
                    ),
                )
                var final = o
                if (o.status == "READY") {
                    status = "Проверьте отклик в окне ниже и нажмите «Отправить» сами. «Пропустить» — к следующей."
                    final = controller.waitUserSubmit(5 * 60_000L) { stop || skipCurrent }
                }
                val st = final.toStatus()
                when {
                    final.status == "CAPTCHA" -> {
                        status = "hh.ru просит подтвердить, что вы не робот. Пройдите проверку в окне ниже вручную, затем запустите сеанс снова."
                        stop = true
                    }
                    st == ApplyStatus.FAILED -> {
                        repo.addApplication(Application(v.id, resume?.hash, ApplyStatus.FAILED, mode, letter, q.eval.score,
                            "${final.detail}; data-qa: ${final.dataQa.take(25).joinToString()}", now()))
                        repo.log("Неизвестный экран на «${v.name}»: ${final.detail}")
                        if (auto) {
                            status = "Неизвестный экран (${final.detail}). Сеанс остановлен — посмотрите окно ниже. Возможно, нужно обновить селекторы в настройках."
                            stop = true
                        } else {
                            status = "Не удалось распознать экран (${final.detail}). Откликнитесь вручную в окне или нажмите «Дальше»."
                            val w = CompletableDeferred<Unit>(); waitingUser = w; w.await(); waitingUser = null
                        }
                    }
                    st != null -> {
                        repo.addApplication(Application(v.id, resume?.hash, st, mode, letter, q.eval.score, final.detail.ifBlank { null }, now()))
                        status = when (st) {
                            ApplyStatus.SENT -> "Отклик отправлен ✓" + if (final.detail == "letter-filled-not-sent") " (hh.ru отправил отклик сразу; письмо вставлено — нажмите «Отправить» у письма)" else ""
                            ApplyStatus.SKIPPED_TEST -> "Пропущено: тестовое задание/анкета"
                            ApplyStatus.SKIPPED_RELOCATION -> "Пропущено: вакансия в другой стране"
                            ApplyStatus.ALREADY_APPLIED -> "Вы уже откликались"
                            ApplyStatus.EXTERNAL -> "Пропущено: отклик на сайте работодателя"
                            else -> st.name
                        }
                        processed++
                    }
                    skipCurrent -> {
                        vm.skip(v, "пропущено в сеансе")
                        status = "Пропущено"
                    }
                    final.status == "TIMEOUT" -> status = "Нет действия 5 минут — к следующей"
                }
                if (stop) break
                if (auto && st == ApplyStatus.SENT) {
                    val pause = Limits.pauseMs(minSec = s.pauseMinSec, maxSec = s.pauseMaxSec.coerceAtLeast(s.pauseMinSec))
                    var left = pause / 1000
                    while (left > 0 && !stop) { status = "Отправлено ✓. Пауза ${left} с"; delay(1000); left-- }
                } else delay(1500)
            }
            if (!stop) status = "Очередь пройдена. Обработано: $processed"
        } finally {
            current = null
            running = false
        }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        Column(Modifier.padding(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!running) {
                    Chips(
                        listOf(ApplyMode.ONE_TAP to "Один тап") + (if (settings.autoEnabled) listOf(ApplyMode.AUTO to "Авто") else emptyList()),
                        mode,
                    ) { mode = it }
                }
            }
            if (!settings.autoEnabled && !running) Text("Режим «Авто» включается в настройках.", style = MaterialTheme.typography.bodySmall)
            current?.let { Text(it, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium) }
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text("Отправлено сегодня: ${sentToday()} · за сеанс: $processed", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!running) {
                    Button(onClick = { processed = 0; running = true }) { Text("Старт") }
                    OutlinedButton(onClick = onClose) { Text("Закрыть") }
                } else {
                    Button(
                        onClick = { stop = true; controller.abort(); waitingUser?.complete(Unit); running = false; status = "Остановлено" },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier.weight(1f),
                    ) { Text("СТОП") }
                    if (mode == ApplyMode.ONE_TAP) OutlinedButton(onClick = { skipCurrent = true; waitingUser?.complete(Unit) }) { Text("Пропустить") }
                    waitingUser?.let { w -> OutlinedButton(onClick = { w.complete(Unit) }) { Text("Дальше") } }
                }
            }
        }
        AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
    }
}
