package ru.fuugft.hhauto.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.core.EXPERIENCE
import ru.fuugft.hhauto.core.ScanFilter
import ru.fuugft.hhauto.core.ScanItem
import ru.fuugft.hhauto.core.ScanRun
import ru.fuugft.hhauto.core.ScanSettings
import ru.fuugft.hhauto.core.WORK_FORMATS
import ru.fuugft.hhauto.work.Scanner
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ScanTab(val title: String) { FOUND("Найденные"), RUNS("Журнал"), SETTINGS("Настройки") }
private enum class Show(val title: String) { ALL("Все"), NEW("Новые"), NOT_SENT("Не в откликах") }
private enum class Sort(val title: String) { DATE("Сначала свежие"), RESPONSES("Меньше откликов"), SALARY("Выше зарплата") }

private val dt = SimpleDateFormat("dd.MM HH:mm", Locale.US)
internal fun time(sec: Long) = dt.format(Date(sec * 1000))

@Composable
fun ScanScreen(app: App, openSearch: () -> Unit) {
    var tab by rememberSaveable { mutableStateOf(ScanTab.FOUND) }
    val progress by Scanner.progress.collectAsStateWithLifecycle()
    val data by app.scan.data.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    // При прокрутке списка вниз шапка прячется — больше места для вакансий.
    var collapsed by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        androidx.compose.animation.AnimatedVisibility(visible = !collapsed || tab != ScanTab.FOUND) {
            Card(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    val s = data.settings
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(app.scan.spec(s.specId)?.name ?: "Специализация не выбрана", fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val last = data.runs.lastOrNull()
                            Text(ScanFilter.describe(s) + (if (s.maxFound > 0) ", до ${s.maxFound}" else "") + " · " +
                                (last?.let { "последнее ${time(it.at)}, новых ${it.added}" } ?: "ещё не сканировали") + " · расписание: " + Scanner.scheduleText(s),
                                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (progress != null) TextButton(onClick = { Scanner.stop(ctx) }) { Text("Стоп") }
                        else Button(onClick = { Scanner.scanNow(ctx) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Text("Сканировать") }
                    }
                    if (progress != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
                        Text(progress.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    }
                }
            }
        }
        if (collapsed && tab == ScanTab.FOUND && progress != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        TabRow(selectedTabIndex = tab.ordinal) {
            ScanTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(t.title) }) }
        }
        when (tab) {
            ScanTab.FOUND -> Found(app, openSearch) { collapsed = it }
            ScanTab.RUNS -> Runs(app, data.runs)
            ScanTab.SETTINGS -> ScanSettingsView(app)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Found(app: App, openSearch: () -> Unit, onCollapse: (Boolean) -> Unit) {
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scrolled by remember { androidx.compose.runtime.derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    androidx.compose.runtime.LaunchedEffect(scrolled) { onCollapse(scrolled) }
    val data by app.scan.data.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    var sort by rememberSaveable { mutableStateOf(Sort.DATE) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var exportMenu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<Pair<java.io.File, ReportFormat>?>(null) }
    var archiveAsk by remember { mutableStateOf(false) }
    var hideArchived by remember { mutableStateOf(true) }
    val last = data.lastScanAt
    val list = data.items.filter {
        when (show) { Show.ALL -> true; Show.NEW -> last > 0 && it.firstSeen >= last; Show.NOT_SENT -> it.sentAt == 0L }
    }.let { l ->
        when (sort) {
            Sort.DATE -> l.sortedByDescending { it.vacancy.publishedAt ?: 0 }
            Sort.RESPONSES -> l.sortedBy { it.vacancy.totalResponses ?: Int.MAX_VALUE }
            Sort.SALARY -> l.sortedByDescending { ru.fuugft.hhauto.core.ScanReport.salaryPoint(it.vacancy) ?: 0 }
        }
    }
    val batch = data.settings.sendBatch.coerceAtLeast(1)
    fun send(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val n = Scanner.sendToApply(app, ids)
        selected = selected - ids.toSet()
        info = "В список откликов (вкладка «Поиск», аккаунт «${app.profiles.state.value.list.firstOrNull { it.id == app.profiles.activeId }?.name ?: ""}») добавлено: $n" +
            (if (n < ids.size) ". Уже были в списке: ${ids.size - n}" else "") + ".\nОтклики запускаются там кнопкой «Откликнуться», блоками по размеру из «Настроек»."
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Show.entries.forEach { s ->
                val n = when (s) { Show.ALL -> data.items.size; Show.NEW -> data.items.count { last > 0 && it.firstSeen >= last }; Show.NOT_SENT -> data.items.count { it.sentAt == 0L } }
                FilterChip(selected = show == s, onClick = { show = s }, label = { Text("${s.title} $n") })
            }
            Column {
                FilterChip(selected = false, onClick = { sortMenu = true }, label = { Text(sort.title) })
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    Sort.entries.forEach { s -> DropdownMenuItem(text = { Text(s.title) }, onClick = { sort = s; sortMenu = false }) }
                }
            }
        }
        val small = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(contentPadding = small, onClick = { selected = if (selected.size == list.size) emptySet() else list.map { it.vacancy.id }.toSet() }) {
                Text(if (selected.isNotEmpty() && selected.size == list.size) "Снять все" else "Отметить все")
            }
            Button(enabled = selected.isNotEmpty(), contentPadding = small, onClick = { send(selected) }) { Text("В отклики: ${selected.size}") }
            val next = list.filter { it.sentAt == 0L }.take(batch).map { it.vacancy.id }
            OutlinedButton(enabled = next.isNotEmpty(), contentPadding = small, onClick = { send(next) }) { Text("Следующие ${next.size} в отклики") }
            OutlinedButton(enabled = data.items.isNotEmpty(), contentPadding = small, onClick = { archiveAsk = true }) { Text("В архив и очистить") }
            Column {
                OutlinedButton(enabled = list.isNotEmpty(), contentPadding = small, onClick = { exportMenu = true }) { Text("Отчёт") }
                DropdownMenu(exportMenu, { exportMenu = false }) {
                    val chosen = list.filter { it.vacancy.id in selected }
                    ReportFormat.entries.forEach { f ->
                        DropdownMenuItem(text = { Text(f.title + if (chosen.isNotEmpty()) " (отмеченные ${chosen.size})" else " (${list.size})") }, onClick = {
                            exportMenu = false
                            val s = data.settings
                            val title = "Вакансии hh.ru: " + (app.scan.spec(s.specId)?.name ?: "")
                            runCatching { ScanExport.build(ctx, f, title, ScanFilter.describe(s), chosen.ifEmpty { list }) }
                                .onSuccess { report = it to f }
                                .onFailure { info = "Не удалось сформировать отчёт: ${it.message}"; ru.fuugft.hhauto.data.FileLog.w("SCAN", "отчёт ${f.name}: ошибка $it") }
                        })
                    }
                }
            }
        }
        HorizontalDivider()
        if (list.isEmpty()) {
            Text(
                if (data.items.isEmpty()) "Пока пусто. Нажмите «Сканировать сейчас» — сканер пройдёт выдачу hh.ru по выбранной сфере и фильтрам из вкладки «Настройки» сканера." else "В этом фильтре ничего нет.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
            )
        }
        LazyColumn(Modifier.weight(1f), state = listState) {
            items(list, key = { it.vacancy.id }) { item ->
                ScanRow(app, item, isNew = last > 0 && item.firstSeen >= last, checked = item.vacancy.id in selected) { c ->
                    selected = if (c) selected + item.vacancy.id else selected - item.vacancy.id
                }
                HorizontalDivider()
            }
        }
    }
    report?.let { (file, fmt) -> ReportDialog(app, file, fmt, "Отчёт готов") { report = null } }
    if (archiveAsk) AlertDialog(
        onDismissRequest = { archiveAsk = false },
        title = { Text("В архив и очистить?") },
        text = {
            Column {
                Text("Все найденные (${data.items.size}) сохранятся в отчёт (HTML и Excel со всеми данными) в «Журнал» → «Архив», затем список очистится.")
                Row(Modifier.fillMaxWidth().clickable { hideArchived = !hideArchived }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(hideArchived, { hideArchived = it }); Text("Не показывать эти вакансии в следующих сканированиях")
                }
            }
        },
        confirmButton = { TextButton(onClick = {
            archiveAsk = false
            val d = app.scan.data.value
            val s = d.settings
            runCatching {
                val spec = app.scan.spec(s.specId)?.name ?: ""
                val items = d.items.sortedByDescending { it.vacancy.publishedAt ?: 0 }
                ScanExport.archive(ctx, "Вакансии hh.ru: $spec", ScanFilter.describe(s), spec, items)
            }.onSuccess { a ->
                val ids = d.items.map { it.vacancy.id }
                app.scan.update { it.copy(items = emptyList(), archives = it.archives + a, hidden = if (hideArchived) it.hidden + ids else it.hidden) }
                selected = emptySet()
                info = "В архиве: ${a.count} вакансий (${a.files.joinToString()}). Список очищен. Архив — во вкладке «Журнал» сканера."
            }.onFailure { info = "Не удалось сохранить архив, список не очищен: ${it.message}" }
        }) { Text("В архив и очистить") } },
        dismissButton = { TextButton(onClick = { archiveAsk = false }) { Text("Отмена") } },
    )
    info?.let { t ->
        AlertDialog(onDismissRequest = { info = null }, text = { Text(t) },
            confirmButton = { TextButton(onClick = { info = null; if (t.startsWith("В список")) openSearch() }) { Text(if (t.startsWith("В список")) "К откликам" else "OK") } },
            dismissButton = { if (t.startsWith("В список")) TextButton(onClick = { info = null }) { Text("Остаться") } })
    }
}

/** Действия с файлом отчёта: посмотреть (HTML), открыть в другом приложении, сохранить на устройство, поделиться. */
@Composable
internal fun ReportDialog(app: App, file: java.io.File, fmt: ReportFormat, title: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var preview by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf<String?>(null) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(CreateDocumentFor()) { uri ->
        if (uri != null) runCatching { ScanExport.saveTo(ctx, file, uri) }
            .onSuccess { app.jobs.toast("Файл сохранён") }.onFailure { info = "Не удалось сохранить: ${it.message}" }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${file.name} · ${(file.length() + 1023) / 1024} КБ", style = MaterialTheme.typography.bodySmall)
                if (fmt == ReportFormat.HTML) Button(onClick = { preview = true }, Modifier.fillMaxWidth()) { Text("Посмотреть") }
                OutlinedButton(onClick = {
                    if (!ScanExport.open(ctx, file, fmt)) info = "На телефоне нет приложения для ${fmt.ext.uppercase()}. Сохраните файл на устройство или поделитесь им."
                }, Modifier.fillMaxWidth()) { Text("Открыть в…") }
                OutlinedButton(onClick = { save.launch(file.name to fmt.mime) }, Modifier.fillMaxWidth()) { Text("Сохранить на устройство") }
                OutlinedButton(onClick = { ScanExport.share(ctx, file, fmt) }, Modifier.fillMaxWidth()) { Text("Поделиться") }
                info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Закрыть") } },
    )
    if (preview) HtmlPreview(file) { preview = false }
}

/** Просмотр HTML-отчёта внутри приложения; ссылки на вакансии открываются в браузере. */
@Composable
private fun HtmlPreview(f: java.io.File, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.name, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = onClose) { Text("Закрыть") }
                }
                androidx.compose.ui.viewinterop.AndroidView(factory = { c ->
                    android.webkit.WebView(c).apply {
                        settings.javaScriptEnabled = false
                        settings.builtInZoomControls = true; settings.displayZoomControls = false
                        settings.loadWithOverviewMode = true; settings.useWideViewPort = true
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest): Boolean {
                                runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }; return true
                            }
                        }
                        loadDataWithBaseURL("https://hh.ru/", f.readText(), "text/html", "utf-8", null)
                    }
                }, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun ScanRow(app: App, item: ScanItem, isNew: Boolean, checked: Boolean, onCheck: (Boolean) -> Unit) {
    val v = item.vacancy
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmIgnore by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { onCheck(!checked) }.padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalMinimumInteractiveComponentSize provides 36.dp) {
            Checkbox(checked = checked, onCheckedChange = onCheck)
        }
        Column(Modifier.weight(1f)) {
            Text(v.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOf(v.company, v.area, v.salaryText().ifBlank { "без зарплаты" }).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val r = v.totalResponses
            val tags = listOfNotNull(if (isNew) "новая" else null, if (item.sentAt > 0) "в откликах" else null, if (v.userTestPresent) "тест" else null, if (v.letterRequired) "письмо обяз." else null)
            Row {
                Text(listOf(r?.let { "откликов $it" }.orEmpty(), EXPERIENCE[v.experience].orEmpty(), age(v.publishedAt)).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    color = when { r == null -> Color.Unspecified; r < 50 -> Color(0xFF1B8A3A); r >= 200 -> MaterialTheme.colorScheme.error; else -> Color.Unspecified })
                if (tags.isNotEmpty()) Text(" · " + tags.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column {
            IconButton(onClick = { menu = true }, modifier = Modifier.width(36.dp)) { Icon(Icons.Filled.MoreVert, "Действия") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Открыть на hh.ru") }, onClick = {
                    menu = false; runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(v.url))) }
                })
                DropdownMenuItem(text = { Text("В отклики") }, onClick = { menu = false; Scanner.sendToApply(app, listOf(v.id)); app.jobs.toast("Добавлено в список откликов") })
                DropdownMenuItem(text = { Text("Игнорировать компанию «${v.company}»") }, onClick = { menu = false; confirmIgnore = true })
                DropdownMenuItem(text = { Text("Убрать из списка") }, onClick = {
                    menu = false; app.scan.update { d -> d.copy(items = d.items.filterNot { it.vacancy.id == v.id }, hidden = d.hidden + v.id) }
                })
            }
        }
    }
    if (confirmIgnore) AlertDialog(
        onDismissRequest = { confirmIgnore = false },
        title = { Text("Игнорировать компанию?") },
        text = { Text("Все вакансии «${v.company}» уберутся из найденных и не будут попадать в будущие сканирования. Вернуть можно в настройках сканера.") },
        confirmButton = { TextButton(onClick = { confirmIgnore = false; Scanner.ignoreCompany(app, item) }) { Text("Игнорировать") } },
        dismissButton = { TextButton(onClick = { confirmIgnore = false }) { Text("Отмена") } },
    )
}

internal fun age(pub: Long?): String {
    pub ?: return ""
    val h = (System.currentTimeMillis() / 1000 - pub) / 3600
    return when { h < 1 -> "только что"; h < 24 -> "$h ч назад"; else -> "${h / 24} дн. назад" }
}

@Composable
private fun Runs(app: App, runs: List<ScanRun>) {
    val ctx = LocalContext.current
    val archives by remember { app.scan.data }.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<java.io.File?>(null) }
    var deleteAsk by remember { mutableStateOf<ru.fuugft.hhauto.core.ScanArchive?>(null) }
    open?.let { f -> ReportDialog(app, f, ScanExport.formatOf(f.name), "Архив") { open = null } }
    deleteAsk?.let { a ->
        AlertDialog(onDismissRequest = { deleteAsk = null }, text = { Text("Удалить архив от ${time(a.at)} (${a.count} вакансий) вместе с файлами?") },
            confirmButton = { TextButton(onClick = {
                a.files.forEach { ScanExport.archiveFile(ctx, it).delete() }
                app.scan.update { d -> d.copy(archives = d.archives - a) }
                deleteAsk = null
            }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { deleteAsk = null }) { Text("Отмена") } })
    }
    Column(Modifier.fillMaxSize()) {
        val arch = archives.archives
        if (arch.isNotEmpty()) {
            Text("Архив (${arch.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp, top = 8.dp))
            arch.reversed().forEach { a ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(start = 4.dp)) {
                        Text("${time(a.at)} · ${a.count} вакансий", style = MaterialTheme.typography.bodyMedium)
                        Text(listOf(a.spec, a.filters).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    a.files.forEach { name ->
                        val f = ScanExport.archiveFile(ctx, name)
                        TextButton(enabled = f.exists(), onClick = { open = f }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                            Text(ScanExport.formatOf(name).ext.uppercase())
                        }
                    }
                    IconButton(onClick = { deleteAsk = a }, modifier = Modifier.width(36.dp)) { Icon(androidx.compose.material.icons.Icons.Filled.Delete, "Удалить") }
                }
            }
            HorizontalDivider()
        }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { shareLogs(ctx) }) { Text("Выгрузить логи") }
            TextButton(enabled = runs.isNotEmpty(), onClick = { app.scan.update { it.copy(runs = emptyList()) } }) { Text("Очистить журнал") }
        }
        if (runs.isEmpty()) Text("Здесь появится каждое сканирование: когда, сколько запросов, сколько найдено и почему отсеяно.", Modifier.padding(16.dp))
        LazyColumn {
            items(runs.reversed(), key = { it.at.toString() + it.requests }) { r ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("${time(r.at)} · ${if (r.scheduled) "по расписанию" else "вручную"} · ${r.tookSec / 60} мин ${r.tookSec % 60} с", fontWeight = FontWeight.SemiBold)
                    Text("${r.spec}: запросов ${r.requests}, получено ${r.scanned}, подходят ${r.matched}, новых ${r.added}", style = MaterialTheme.typography.bodySmall)
                    if (r.dropped.isNotEmpty()) Text("Отсеяно: " + r.dropped.entries.joinToString(", ") { "${it.key} — ${it.value}" }, style = MaterialTheme.typography.bodySmall)
                    if (r.problem.isNotBlank()) Text(r.problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
            }
        }
    }
}

private val AREAS = listOf("113" to "Россия", "1" to "Москва", "2" to "Санкт-Петербург", "16" to "Беларусь", "40" to "Казахстан", "" to "Все страны")
internal val INTERVALS = listOf(1 to "каждый час", 3 to "каждые 3 ч", 6 to "каждые 6 ч", 12 to "каждые 12 ч", 24 to "раз в день")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScanSettingsView(app: App) {
    val data by app.scan.data.collectAsStateWithLifecycle()
    val s = data.settings
    val ctx = LocalContext.current
    var specMenu by remember { mutableStateOf(false) }
    var rolesDialog by remember { mutableStateOf(false) }
    fun set(f: (ScanSettings) -> ScanSettings) = app.scan.settings(f)
    fun setSchedule(f: (ScanSettings) -> ScanSettings) { app.scan.settings(f); Scanner.reschedule(ctx, app.scan.data.value.settings) }
    val spec = app.scan.spec(s.specId)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
        Head("Сфера (специализация hh.ru)")
        Column {
            OutlinedButton(onClick = { specMenu = true }, Modifier.fillMaxWidth()) { Text(spec?.name ?: "Выбрать") }
            DropdownMenu(specMenu, { specMenu = false }) {
                app.scan.specs.forEach { sp -> DropdownMenuItem(text = { Text(sp.name) }, onClick = { specMenu = false; set { it.copy(specId = sp.id, roleIds = emptySet()) } }) }
            }
        }
        TextButton(onClick = { rolesDialog = true }) {
            Text(if (s.roleIds.isEmpty()) "Профессии: все (${spec?.roles?.size ?: 0})" else "Профессии: выбрано ${s.roleIds.size} из ${spec?.roles?.size ?: 0}")
        }
        Txt("Слова в поиске (необязательно)", s.text) { t -> set { it.copy(text = t) } }

        Head("Регион и формат")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AREAS.forEach { (id, name) -> FilterChip(selected = s.area == id, onClick = { set { it.copy(area = id) } }, label = { Text(name) }) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            WORK_FORMATS.forEach { (k, name) -> FilterChip(selected = k in s.formats, onClick = { set { it.copy(formats = it.formats.toggle(k)) } }, label = { Text(name) }) }
        }
        Hint("Ничего не выбрано — любой формат.")

        Head("Фильтры")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EXPERIENCE.forEach { (k, name) -> FilterChip(selected = k in s.experience, onClick = { set { it.copy(experience = it.experience.toggle(k)) } }, label = { Text(name) }) }
        }
        Hint("Опыт: ничего не выбрано — любой.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("За дней (1–30)", s.days, Modifier.weight(1f)) { v -> set { it.copy(days = v.coerceIn(1, 30)) } }
            Num("Откликов меньше", s.maxResponses, Modifier.weight(1f)) { v -> set { it.copy(maxResponses = v) } }
        }
        Hint("«Откликов меньше» 0 — без ограничения.")
        Toggle("Только с зарплатой", s.onlyWithSalary) { c -> set { it.copy(onlyWithSalary = c) } }
        Num("Зарплата от, ₽ (0 — не важно)", s.minSalary.toInt()) { v -> set { it.copy(minSalary = v.toLong()) } }
        Txt("В названии есть хотя бы одно (через запятую)", s.titleInclude) { t -> set { it.copy(titleInclude = t) } }
        Toggle("Искать эти слова сразу на hh.ru (по названию)", s.titleToSearch) { c -> set { it.copy(titleToSearch = c) } }
        Hint("hh.ru сам отдаёт только вакансии с этими словами в названии — меньше страниц и упора в предел 2000. Работает, если «Слова в поиске» пусты. Короткие слова (ИИ, ИТ) hh.ru ищет как отдельные слова.")
        Txt("Исключить, если в названии есть", s.titleExclude) { t -> set { it.copy(titleExclude = t) } }
        Toggle("Пропускать вакансии с тестом", s.skipTests) { c -> set { it.copy(skipTests = c) } }
        Toggle("Пропускать с обязательным письмом", s.skipLetterRequired) { c -> set { it.copy(skipLetterRequired = c) } }

        Head("Дубли")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ru.fuugft.hhauto.core.DupMode.entries.forEach { m ->
                FilterChip(selected = s.dupMode == m, onClick = {
                    set { it.copy(dupMode = m) }
                    app.scan.update { d -> ru.fuugft.hhauto.core.ScanEngine.dedupe(d, d.settings) }
                }, label = { Text(m.ru) })
            }
        }
        Hint("Дубль — вакансия той же компании с тем же названием (город в скобках и регион не учитываются), обычно одна вакансия в разных городах.\n• «Показывать один раз» (по умолчанию): вакансия показывается один раз, остальные города скрываются — и сейчас, и в следующих сканированиях; компания не в игноре, другие её вакансии показываются.\n• «Компанию в игнор»: компания с дублями уходит в игнор целиком (вернуть — ниже).\n• «Показывать все»: без обработки дублей.")

        Head("Объём")
        Num("Сканировать до N подходящих вакансий (0 — все)", s.maxFound) { v -> set { it.copy(maxFound = v) } }
        Num("Порция «Следующие N в отклики»", s.sendBatch) { v -> set { it.copy(sendBatch = v.coerceIn(1, 500)) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Num("Предел запросов", s.maxPages, Modifier.weight(1f)) { v -> set { it.copy(maxPages = v.coerceIn(1, 1000)) } }
            Num("Хранить, дней", s.keepDays, Modifier.weight(1f)) { v -> set { it.copy(keepDays = v.coerceIn(1, 365)) } }
        }
        Head("Как читать выдачу")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ru.fuugft.hhauto.core.ReadVia.entries.forEach { m -> FilterChip(selected = s.readVia == m, onClick = { set { it.copy(readVia = m) } }, label = { Text(m.ru) }) }
        }
        Hint("Запрос — одна страница выдачи hh.ru (до 100 вакансий), пауза между запросами 2–4 с. «Встроенный браузер» (по умолчанию) открывает выдачу так же, как вкладка «Поиск», с вашим входом — надёжнее. «HTTP» — без браузера и быстрее, но на части сетей hh.ru отвечает на него предупреждением о VPN или не отвечает; тогда сканер сам перейдёт на браузер.")

        Head("Расписание")
        Toggle("Сканировать в фоне по расписанию", s.scheduleOn) { c -> setSchedule { it.copy(scheduleOn = c) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            INTERVALS.forEach { (h, name) -> FilterChip(selected = s.intervalHours == h, onClick = { setSchedule { it.copy(intervalHours = h) } }, label = { Text(name) }) }
        }
        if (s.intervalHours >= 24) {
            var t by remember(s.dailyMinute) { mutableStateOf("%02d:%02d".format(s.dailyMinute / 60, s.dailyMinute % 60)) }
            OutlinedTextField(t, { v ->
                t = v
                Regex("^(\\d{1,2}):(\\d{2})$").find(v.trim())?.destructured?.let { (h, m) ->
                    val hh = h.toInt(); val mm = m.toInt()
                    if (hh in 0..23 && mm in 0..59) setSchedule { it.copy(dailyMinute = hh * 60 + mm) }
                }
            }, label = { Text("Время, ЧЧ:ММ") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Toggle("Уведомлять о новых вакансиях", s.notifyNew) { c -> set { it.copy(notifyNew = c) } }
        Hint("Android запускает фоновые задачи примерно в заданное время: при экономии батареи возможна задержка. Если hh.ru ограничит доступ (капча, 403), сканер остановится и выключит расписание.")

        Head("Игнорируемые компании (${data.ignored.size})")
        if (data.ignored.isEmpty()) Hint("Пусто. Добавить: «⋮» у вакансии → «Игнорировать компанию».")
        data.ignored.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, Modifier.weight(1f))
                TextButton(onClick = { app.scan.update { d -> d.copy(ignored = d.ignored - c) } }) { Text("Вернуть") }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { set { ScanSettings(scheduleOn = it.scheduleOn, intervalHours = it.intervalHours, dailyMinute = it.dailyMinute) } }) { Text("Фильтры по умолчанию") }
        OutlinedButton(onClick = { app.scan.update { it.copy(items = emptyList(), dupKeys = emptyMap()) } }) { Text("Очистить найденные") }
        if (data.hidden.isNotEmpty()) OutlinedButton(onClick = { app.scan.update { it.copy(hidden = emptySet()) } }) { Text("Вернуть убранные вручную (${data.hidden.size})") }
        Spacer(Modifier.height(24.dp))
    }

    if (rolesDialog && spec != null) {
        var chosen by remember { mutableStateOf(s.roleIds) }
        AlertDialog(
            onDismissRequest = { rolesDialog = false },
            title = { Text(spec.name) },
            text = {
                LazyColumn {
                    items(spec.roles, key = { it.id }) { r ->
                        Row(Modifier.fillMaxWidth().clickable { chosen = chosen.toggle(r.id) }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(r.id in chosen, { chosen = chosen.toggle(r.id) }); Text(r.name)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { rolesDialog = false; set { it.copy(roleIds = chosen) } }) { Text(if (chosen.isEmpty()) "Все" else "Готово (${chosen.size})") } },
            dismissButton = { TextButton(onClick = { chosen = emptySet() }) { Text("Сбросить") } },
        )
    }
}

private fun <T> Set<T>.toggle(x: T) = if (x in this) this - x else this + x

@Composable internal fun Head(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
@Composable internal fun Hint(t: String) = Text(t, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Spacer(Modifier.width(8.dp)); Switch(value, onChange)
    }
}

@Composable
internal fun Num(label: String, value: Int, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(text, { t -> text = t.filter(Char::isDigit).take(9); text.toIntOrNull()?.let(onChange) },
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = modifier.padding(vertical = 3.dp))
}

@Composable
internal fun Txt(label: String, value: String, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    OutlinedTextField(text, { t -> text = t; onChange(t) }, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp))
}
