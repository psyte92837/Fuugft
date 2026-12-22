package ru.fuugft.hhauto.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.SearchCollect
import ru.fuugft.hhauto.core.ru
import ru.fuugft.hhauto.data.Item

@Composable
fun SearchScreen(app: App) {
    val d by app.repo.data.collectAsStateWithLifecycle()
    val busy by app.jobs.busy.collectAsStateWithLifecycle()
    val url by app.browser.url.collectAsStateWithLifecycle()
    var showList by rememberSaveable { mutableStateOf(false) }
    val openCaptcha by app.openCaptcha.collectAsStateWithLifecycle()
    if (openCaptcha) d.captcha?.let { c ->
        CaptchaDialog(app, c, onDismiss = { app.openCaptcha.value = false }, openVacancy = { showList = false; app.browser.load(c.url) })
    }

    val openUrl by app.openUrl.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(openUrl) { openUrl?.let { showList = false; app.browser.load(it); app.openUrl.value = null } }
    val vpn by ru.fuugft.hhauto.work.Scanner.vpnPending.collectAsStateWithLifecycle()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    Column(Modifier.fillMaxSize()) {
        if (vpn) {
            androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text("Сканер остановлен: hh.ru пишет «VPN мешает работе сайта»", style = MaterialTheme.typography.titleSmall)
                    Text("Если VPN не используете — нажмите на странице ниже «Я не использую VPN», затем «Перезапустить сканер». Если VPN включён — отключите его или исключите из него приложение.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { ru.fuugft.hhauto.work.Scanner.vpnPending.value = false; ru.fuugft.hhauto.work.Scanner.scanNow(ctx); app.openTab.value = "SCAN" }) { Text("Перезапустить сканер") }
                        TextButton(onClick = { ru.fuugft.hhauto.work.Scanner.vpnPending.value = false }) { Text("Скрыть") }
                    }
                }
            }
        }
        d.captcha?.let { c ->
            androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp)) {
                    Text("Отклики на паузе: hh.ru просит проверку", style = MaterialTheme.typography.titleSmall)
                    Text("Нажмите «Ввести капчу» и введите текст с картинки — блок продолжится сам.",
                        style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { app.openCaptcha.value = true }, enabled = busy == null) { Text("Ввести капчу") }
                        androidx.compose.material3.OutlinedButton(onClick = { app.actions.applyChecked() }, enabled = busy == null) { Text("Продолжить") }
                        androidx.compose.material3.TextButton(onClick = {
                            app.repo.update { it.copy(captcha = null) }; ru.fuugft.hhauto.work.CaptchaNotifier.cancel(app)
                        }) { Text("Скрыть") }
                    }
                }
            }
        }
        TabRow(selectedTabIndex = if (showList) 1 else 0) {
            Tab(selected = !showList, onClick = { showList = false }, text = { Text("hh.ru") })
            Tab(selected = showList, onClick = { showList = true }, text = { Text("Список (${d.list.size})") })
        }
        if (!showList) {
            BackHandler(enabled = app.browser.canGoBack()) { app.browser.goBack() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                val isSearch = SearchCollect.isSearchUrl(url)
                Text(
                    if (isSearch) "Найдите вакансии и нажмите «Собрать»" else "Введите запрос в поиск hh.ru",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = {
                    app.actions.collect(app.browser.currentUrl())
                    showList = true
                }, enabled = busy == null && isSearch) { Text("Собрать за ${d.settings.days} дн.") }
            }
            val profileId = app.profiles.state.collectAsStateWithLifecycle().value.activeId
            androidx.compose.runtime.key(profileId) { // смена аккаунта — новый браузер со своим входом
                AndroidView(
                    factory = { app.browser.view().also { (it.parent as? android.view.ViewGroup)?.removeView(it) } },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else {
            ResultList(app, d.list, busy, openBrowser = { showList = false })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResultList(app: App, list: List<Item>, busy: String?, openBrowser: () -> Unit) {
    val repo = app.repo
    val pending = list.filter { it.status == null }
    val checked = pending.count { it.checked }
    val allChecked = pending.isNotEmpty() && pending.all { it.checked }

    if (list.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Список пуст. Откройте hh.ru, выполните поиск и нажмите «Собрать».")
            TextButton(onClick = openBrowser) { Text("Открыть hh.ru") }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = allChecked, onCheckedChange = { c ->
                repo.update { d -> d.copy(list = d.list.map { if (it.status == null) it.copy(checked = c) else it }) }
            })
            Text("Все · отмечено $checked из ${pending.size}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = {
                repo.update { d -> d.copy(list = d.list.filter { it.checked || it.status != null }) }
            }, enabled = busy == null && checked < pending.size) { Text("Убрать неотмеченные") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { app.actions.applyChecked() }, enabled = busy == null && checked > 0, modifier = Modifier.weight(1f)) {
                val block = minOf(checked, app.repo.data.value.settings.batchSize)
                Text(if (checked > block) "Откликнуться: $block из $checked" else "Откликнуться ($checked)")
            }
            OutlinedButton(onClick = { repo.update { it.copy(list = emptyList()) } }, enabled = busy == null) { Text("Очистить") }
        }
        Text(
            "Свайп или ✕ — убрать из списка. Тест и ошибки пропускаются автоматически." +
                if (!repo.data.value.settings.letterEnabled) " Вакансии с обязательным письмом пропускаются (письмо выключено в настройках)." else "",
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
        )
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.vacancy.id }) { item ->
                val remove = { repo.update { d -> d.copy(list = d.list.filter { it.vacancy.id != item.vacancy.id }) } }
                val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
                    if (v != SwipeToDismissBoxValue.Settled) { remove(); true } else false
                })
                SwipeToDismissBox(
                    state = state,
                    backgroundContent = { Box(Modifier.fillMaxSize().background(Color(0x22D6001C))) },
                ) {
                    VacancyRow(app, item, remove)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun VacancyRow(app: App, item: Item, remove: () -> Unit) {
    val v = item.vacancy
    val letterOn = app.repo.data.value.settings.letterEnabled
    val pre = app.actions.willSkip(v, letterOn)
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .clickable(enabled = item.status == null) {
                app.repo.update { d -> d.copy(list = d.list.map { if (it.vacancy.id == v.id) it.copy(checked = !it.checked) else it }) }
            }
            .padding(end = 4.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = item.checked && item.status == null, enabled = item.status == null, onCheckedChange = { c ->
            app.repo.update { d -> d.copy(list = d.list.map { if (it.vacancy.id == v.id) it.copy(checked = c) else it }) }
        })
        Column(Modifier.weight(1f)) {
            Text(v.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val meta = listOf(v.company, v.salaryText(), v.totalResponses?.let { "откликов $it" }.orEmpty(), ageText(v.publishedAt))
                .filter { it.isNotBlank() }.joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val status = item.status
            when {
                status != null -> Text(
                    status.ru(), style = MaterialTheme.typography.labelMedium,
                    color = if (status == ApplyStatus.SENT) Color(0xFF1B8A3A) else MaterialTheme.colorScheme.error,
                )
                pre == ApplyStatus.SKIPPED_TEST -> Text("тест — будет пропущена", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                pre == ApplyStatus.SKIPPED_LETTER -> Text("нужно письмо — будет пропущена", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                v.letterRequired -> Text("письмо обязательно — будет приложено", style = MaterialTheme.typography.labelMedium)
            }
        }
        IconButton(onClick = remove) { Icon(Icons.Filled.Close, contentDescription = "Убрать") }
    }
}

private fun ageText(pub: Long?): String {
    pub ?: return ""
    val h = (System.currentTimeMillis() / 1000 - pub) / 3600
    return when {
        h < 1 -> "только что"
        h < 24 -> "$h ч назад"
        else -> "${h / 24} дн. назад"
    }
}
