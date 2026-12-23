package ru.fuugft.hhauto.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.core.ThreadsLogic
import ru.fuugft.hhauto.core.ThreadsPost
import ru.fuugft.hhauto.core.ThreadsSettings
import ru.fuugft.hhauto.work.ThreadsMonitor
import java.io.File

private enum class TTab(val title: String) { POSTS("Посты"), RUNS("Журнал"), SETTINGS("Настройки") }

@Composable
fun ThreadsScreen(app: App, openLogin: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(TTab.POSTS) }
    val progress by ThreadsMonitor.progress.collectAsStateWithLifecycle()
    val data by app.threads.data.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Card(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Threads: упоминания вакансий", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        val last = data.runs.lastOrNull()
                        Text("Запросов ${ThreadsLogic.queries(data.settings).size} · " + (last?.let { "последний ${time(it.at)}, новых ${it.added}" } ?: "ещё не запускали") +
                            " · расписание: " + ThreadsMonitor.scheduleText(data.settings), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (progress != null) TextButton(onClick = { ThreadsMonitor.stop(ctx) }) { Text("Стоп") }
                    else Button(onClick = { ThreadsMonitor.scanNow(ctx) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Искать") }
                }
                if (progress != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                    Text(progress.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (data.runs.lastOrNull()?.problem?.startsWith(ThreadsMonitor.LOGIN_MARK) == true || data.runs.isEmpty())
                    TextButton(onClick = openLogin, contentPadding = PaddingValues(0.dp)) { Text("Войти в Threads") }
            }
        }
        TabRow(selectedTabIndex = tab.ordinal) { TTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.title) }) } }
        when (tab) {
            TTab.POSTS -> Posts(app)
            TTab.RUNS -> TRuns(app, openLogin)
            TTab.SETTINGS -> TSettings(app, openLogin)
        }
    }
}

@Composable
private fun Posts(app: App) {
    val ctx = LocalContext.current
    val data by app.threads.data.collectAsStateWithLifecycle()
    var onlyNew by rememberSaveable { mutableStateOf(false) }
    var report by remember { mutableStateOf<Pair<File, ReportFormat>?>(null) }
    var menu by remember { mutableStateOf(false) }
    val lastRun = data.runs.lastOrNull()?.let { it.at - it.tookSec - 5 } ?: 0
    val list = data.posts.filter { !onlyNew || it.firstSeen >= lastRun }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(!onlyNew, { onlyNew = false }, label = { Text("Все ${data.posts.size}") })
            FilterChip(onlyNew, { onlyNew = true }, label = { Text("Новые ${data.posts.count { it.firstSeen >= lastRun }}") })
            Column {
                OutlinedButton(enabled = list.isNotEmpty(), onClick = { menu = true }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Отчёт") }
                DropdownMenu(menu, { menu = false }) {
                    listOf(ReportFormat.HTML, ReportFormat.CSV).forEach { f ->
                        DropdownMenuItem(text = { Text(f.title) }, onClick = {
                            menu = false
                            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date())
                            val file = File(ctx.cacheDir, "threads_$stamp.${f.ext}")
                            if (f == ReportFormat.HTML) file.writeText(ThreadsLogic.html(list, "Threads: упоминания вакансий")) else file.writeText(ThreadsLogic.csv(list))
                            report = file to f
                        })
                    }
                }
            }
            TextButton(enabled = data.posts.isNotEmpty(), onClick = { app.threads.update { it.copy(posts = emptyList()) } }) { Text("Очистить") }
        }
        HorizontalDivider()
        if (list.isEmpty()) Text("Пока пусто. Войдите в Threads, задайте запросы в «Настройках» и нажмите «Искать».", Modifier.padding(16.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(list, key = { it.id }) { p -> PostRow(app, p, p.firstSeen >= lastRun); HorizontalDivider() }
        }
    }
    report?.let { (f, fmt) -> ReportDialog(app, f, fmt, "Отчёт готов") { report = null } }
}

@Composable
private fun PostRow(app: App, p: ThreadsPost, isNew: Boolean) {
    val ctx = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("@${p.user}" + (if (p.postedAt > 0) " · ${age(p.postedAt)}" else "") + " · «${p.query}»" + if (isNew) " · новый" else "",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Column {
                TextButton(onClick = { menu = true }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("⋮") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Открыть в Threads") }, onClick = { menu = false; openExternal(ctx, p.url) })
                    DropdownMenuItem(text = { Text("Копировать текст") }, onClick = {
                        menu = false
                        ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Threads", p.text + "\n" + p.url))
                        app.jobs.toast("Скопировано")
                    })
                    DropdownMenuItem(text = { Text("Убрать") }, onClick = {
                        menu = false
                        app.threads.update { d -> d.copy(posts = d.posts.filterNot { it.id == p.id }, hidden = (d.hidden + p.id).toList().takeLast(20000).toSet()) }
                    })
                }
            }
        }
        Text(p.text.ifBlank { "(текст не прочитан — откройте пост)" }, style = MaterialTheme.typography.bodyMedium, maxLines = if (expanded) 100 else 5, overflow = TextOverflow.Ellipsis)
    }
}

private fun openExternal(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun TRuns(app: App, openLogin: () -> Unit) {
    val ctx = LocalContext.current
    val data by app.threads.data.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { shareLogs(ctx) }) { Text("Выгрузить логи") }
            TextButton(onClick = { app.threads.update { it.copy(runs = emptyList()) } }) { Text("Очистить журнал") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(data.runs.reversed()) { r ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text("${time(r.at)} · ${if (r.scheduled) "по расписанию" else "вручную"} · ${r.tookSec} с", style = MaterialTheme.typography.bodyMedium)
                    Text("Запросов ${r.queries}, постов ${r.seen}, подходят ${r.matched}, новых ${r.added}", style = MaterialTheme.typography.bodySmall)
                    if (r.problem.isNotBlank()) Text(r.problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TSettings(app: App, openLogin: () -> Unit) {
    val ctx = LocalContext.current
    val data by app.threads.data.collectAsStateWithLifecycle()
    val s = data.settings
    fun set(f: (ThreadsSettings) -> ThreadsSettings) = app.threads.settings(f)
    fun setSchedule(f: (ThreadsSettings) -> ThreadsSettings) { app.threads.settings(f); ThreadsMonitor.reschedule(ctx, app.threads.data.value.settings) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Head("Вход")
        Hint("Поиск Threads работает с вашим входом. Вход — во встроенном браузере вкладки «Поиск», через аккаунт Instagram/Threads. Приложение только читает выдачу поиска: ничего не нажимает, не лайкает и не публикует.")
        OutlinedButton(onClick = openLogin, Modifier.fillMaxWidth()) { Text("Войти в Threads") }

        Head("Что искать")
        var q by remember { mutableStateOf(s.queries) }
        OutlinedTextField(q, { t -> q = t; set { it.copy(queries = t) } }, label = { Text("Запросы (через запятую или с новой строки)") },
            minLines = 3, modifier = Modifier.fillMaxWidth())
        Toggle("Сначала свежие (вкладка «Последние»)", s.recent) { c -> set { it.copy(recent = c) } }
        Txt("В тексте есть хотя бы одно (пусто — все)", s.include) { t -> set { it.copy(include = t) } }
        Txt("Исключить, если в тексте есть", s.exclude) { t -> set { it.copy(exclude = t) } }
        Num("Не старше, дней (0 — любые)", s.maxAgeDays) { v -> set { it.copy(maxAgeDays = v.coerceIn(0, 365)) } }
        Num("Прокруток выдачи на запрос", s.scrolls) { v -> set { it.copy(scrolls = v.coerceIn(0, 30)) } }
        Hint("Каждая прокрутка подгружает ещё порцию постов (пауза 2–3,5 с). Между запросами пауза 3–6 с.")
        Num("Хранить посты, дней", s.keepDays) { v -> set { it.copy(keepDays = v.coerceIn(1, 365)) } }

        Head("Расписание")
        Toggle("Искать в фоне по расписанию", s.scheduleOn) { c -> setSchedule { it.copy(scheduleOn = c) } }
        if (s.scheduleOn) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                INTERVALS.forEach { (h, t) -> FilterChip(s.intervalHours == h, { setSchedule { it.copy(intervalHours = h) } }, label = { Text(t) }) }
            }
            if (s.intervalHours >= 24) {
                var hm by remember { mutableStateOf("%02d:%02d".format(s.dailyMinute / 60, s.dailyMinute % 60)) }
                OutlinedTextField(hm, { t ->
                    hm = t
                    Regex("^(\\d{1,2}):(\\d{2})$").find(t.trim())?.destructured?.let { (h, m) ->
                        if (h.toInt() in 0..23 && m.toInt() in 0..59) setSchedule { it.copy(dailyMinute = h.toInt() * 60 + m.toInt()) }
                    }
                }, label = { Text("Время, ЧЧ:ММ") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        Toggle("Уведомлять о новых постах", s.notifyNew) { c -> set { it.copy(notifyNew = c) } }
        Hint("Если Threads попросит войти, придёт уведомление; нажмите его, войдите и запустите поиск снова.")
        TextButton(enabled = data.hidden.isNotEmpty(), onClick = { app.threads.update { it.copy(hidden = emptySet()) } }) { Text("Вернуть убранные (${data.hidden.size})") }
    }
}
