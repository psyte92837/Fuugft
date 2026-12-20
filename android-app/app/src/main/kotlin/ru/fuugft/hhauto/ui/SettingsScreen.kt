package ru.fuugft.hhauto.ui

import android.webkit.CookieManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.serialization.json.Json
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.BuildConfig

@Composable
private fun Title(t: String) = Text(t, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

@Composable
private fun NumberField(label: String, value: Int, modifier: Modifier = Modifier, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text, onValueChange = { t -> text = t.filter(Char::isDigit); text.toIntOrNull()?.let(onChange) },
        label = { Text(label) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier.padding(vertical = 3.dp),
    )
}

@Composable
fun SettingsScreen(app: App, openSearch: () -> Unit) {
    val d by app.repo.data.collectAsStateWithLifecycle()
    val busy by app.jobs.busy.collectAsStateWithLifecycle()
    val s = d.settings
    var letter by remember(s.letterText) { mutableStateOf(s.letterText) }
    var selectors by remember { mutableStateOf(s.selectorsOverride) }
    var advanced by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState())) {
        Title("Резюме для откликов")
        Text("Войдите на hh.ru во вкладке «Поиск», затем загрузите список резюме и отметьте нужное.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { app.actions.loadResumes() }, enabled = busy == null) { Text(if (s.resumes.isEmpty()) "Загрузить мои резюме" else "Обновить список") }
            OutlinedButton(onClick = { app.browser.load("https://hh.ru/account/login?backurl=%2Fapplicant%2Fresumes"); openSearch() }) { Text("Войти на hh.ru") }
        }
        s.resumes.forEach { r ->
            Row(Modifier.fillMaxWidth().clickable { app.repo.settings { it.copy(resumeHash = r.hash) } }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = r.hash == s.resumeHash, onCheckedChange = { app.repo.settings { it.copy(resumeHash = r.hash) } })
                Text(r.title)
            }
        }
        if (s.resumes.isNotEmpty() && s.resume == null) Text("Отметьте резюме галочкой", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

        Title("Сопроводительное письмо")
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Прикладывать письмо", Modifier.weight(1f))
            Switch(checked = s.letterEnabled, onCheckedChange = { c -> app.repo.settings { it.copy(letterEnabled = c, letterText = letter) } })
        }
        Text(
            if (s.letterEnabled) "Письмо прикладывается ко всем откликам; вакансии, где письмо обязательно, тоже получают отклик."
            else "Без письма. Вакансии, где письмо обязательно, пропускаются.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = letter, onValueChange = { letter = it }, label = { Text("Текст письма") },
            minLines = 5, maxLines = 14, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { app.repo.settings { it.copy(letterText = letter) }; app.jobs.toast("Письмо сохранено") }, enabled = letter != s.letterText) { Text("Сохранить письмо") }
            Text("  ${letter.length} знаков", style = MaterialTheme.typography.bodySmall)
        }

        Title("Фильтр по названию")
        var inc by remember(s.titleInclude) { mutableStateOf(s.titleInclude) }
        var exc by remember(s.titleExclude) { mutableStateOf(s.titleExclude) }
        Text("Слова через запятую. Регистр и 1C/1С не важны. Работает при сборе; к уже собранному списку — кнопкой ниже.", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = inc, onValueChange = { inc = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("В названии есть хотя бы одно") }, placeholder = { Text("1с, программист, разработчик") })
        OutlinedTextField(value = exc, onValueChange = { exc = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Исключить, если есть") }, placeholder = { Text("стажер, консультант, кладовщик") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { app.repo.settings { it.copy(titleInclude = inc, titleExclude = exc) }; app.jobs.toast("Фильтр сохранён") },
                enabled = inc != s.titleInclude || exc != s.titleExclude) { Text("Сохранить") }
            OutlinedButton(onClick = {
                app.repo.settings { it.copy(titleInclude = inc, titleExclude = exc) }
                val n = app.actions.applyTitleFilter()
                app.jobs.toast(if (n > 0) "Из списка убрано вакансий: $n" else "Все вакансии списка подходят под фильтр")
            }, enabled = busy == null) { Text("Применить к списку") }
        }

        Title("Сбор и отклики")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("За сколько дней", s.days, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(days = v.coerceIn(1, 30)) } }
            NumberField("Максимум вакансий", s.maxCount, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(maxCount = v.coerceIn(1, 500)) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Пауза от, с", s.pauseMinSec, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(pauseMinSec = v.coerceIn(2, 600)) } }
            NumberField("до, с", s.pauseMaxSec, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(pauseMaxSec = v.coerceIn(2, 900)) } }
        }
        NumberField("Блок: откликов за одно нажатие", s.batchSize, Modifier.fillMaxWidth()) { v -> app.repo.settings { it.copy(batchSize = v.coerceIn(1, 500)) } }
        Text("Перерыв: после каждых N откликов (0 — без перерывов), длительность в минутах. Оба значения выбираются случайно в диапазоне.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Каждые от", s.breakEveryMin, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(breakEveryMin = v.coerceIn(0, 500)) } }
            NumberField("до", s.breakEveryMax, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(breakEveryMax = v.coerceIn(0, 500)) } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("Перерыв от, мин", s.breakMinMinutes, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(breakMinMinutes = v.coerceIn(1, 180)) } }
            NumberField("до, мин", s.breakMaxMinutes, Modifier.weight(1f)) { v -> app.repo.settings { it.copy(breakMaxMinutes = v.coerceIn(1, 240)) } }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("После капчи до конца дня — щадящий режим (паузы ×2, перерыв каждые 5–7)", Modifier.weight(1f))
            Switch(checked = s.gentleAfterCaptcha, onCheckedChange = { c -> app.repo.settings { it.copy(gentleAfterCaptcha = c) } })
        }
        var shareText by remember(s.captchaShareText) { mutableStateOf(s.captchaShareText) }
        OutlinedTextField(value = shareText, onValueChange = { shareText = it }, minLines = 1, maxLines = 4, modifier = Modifier.fillMaxWidth(),
            label = { Text("Текст к картинке капчи в «Поделиться»") })
        if (shareText != s.captchaShareText) TextButton(onClick = { app.repo.settings { it.copy(captchaShareText = shareText) }; app.jobs.toast("Текст сохранён") }) { Text("Сохранить текст") }
        NumberField("Напомнить о капче через, мин (0 — не напоминать)", s.captchaReminderMin, Modifier.fillMaxWidth()) { v -> app.repo.settings { it.copy(captchaReminderMin = v.coerceIn(0, 1440)) } }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Откликаться на вакансии в других странах", Modifier.weight(1f))
            Switch(checked = s.relocationConfirm, onCheckedChange = { c -> app.repo.settings { it.copy(relocationConfirm = c) } })
        }
        Text("Вакансии с тестом и любые ошибки пропускаются. При капче hh.ru процесс останавливается — пройдите проверку во вкладке «Поиск» и запустите снова. У hh.ru есть дневной лимит откликов (около 200).", style = MaterialTheme.typography.bodySmall)

        Title("Аккаунт")
        TextButton(onClick = {
            ru.fuugft.hhauto.data.WebProfiles.cookies(app.profiles.activeId).let { cm -> cm.removeAllCookies(null); cm.flush() }
            app.repo.settings { it.copy(resumes = emptyList(), resumeHash = null) }
            app.browser.load("https://hh.ru/")
            app.jobs.toast("Вы вышли из hh.ru в приложении")
        }) { Text("Выйти из hh.ru") }

        val ctx = androidx.compose.ui.platform.LocalContext.current
        TextButton(onClick = { shareLogs(ctx) }) { Text("Выгрузить логи") }
        TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "Скрыть дополнительно" else "Дополнительно: селекторы hh.ru") }
        if (advanced) {
            Text("Если hh.ru поменял разметку, вставьте исправленный JSON (формат как assets/hh_selectors.json). Пусто — встроенные.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(value = selectors, onValueChange = { selectors = it }, label = { Text("JSON селекторов") }, minLines = 4, maxLines = 12, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (selectors.isBlank() || runCatching { Json.parseToJsonElement(selectors) }.isSuccess) {
                        app.repo.settings { it.copy(selectorsOverride = selectors.trim()) }; app.jobs.toast("Сохранено")
                    } else app.jobs.toast("Некорректный JSON")
                }) { Text("Сохранить") }
                TextButton(onClick = { selectors = app.repo.selectorsJson() }) { Text("Показать текущие") }
            }
        }
        Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 16.dp))
    }
}
