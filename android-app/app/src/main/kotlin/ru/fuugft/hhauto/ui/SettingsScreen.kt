package ru.fuugft.hhauto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import ru.fuugft.hhauto.BuildConfig
import ru.fuugft.hhauto.core.Limits
import ru.fuugft.hhauto.core.Prompts
import ru.fuugft.hhauto.core.llm.GeminiClient
import ru.fuugft.hhauto.core.llm.ProviderType
import ru.fuugft.hhauto.core.llm.maskKey

private val PRESETS = listOf(
    "OpenAI" to "https://api.openai.com/v1",
    "OpenRouter" to "https://openrouter.ai/api/v1",
    "DeepSeek" to "https://api.deepseek.com/v1",
    "Gemini (OpenAI-совм.)" to "https://generativelanguage.googleapis.com/v1beta/openai",
    "Ollama" to "http://192.168.1.10:11434/v1",
)

@Composable
fun SettingsScreen(vm: MainVm, openAccount: () -> Unit) {
    val d by vm.data.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var s by remember(d.settings) { mutableStateOf(d.settings) }
    val provider = s.llm.provider
    var key by remember(provider) { mutableStateOf("") }
    val savedKey = vm.repo.apiKey(provider.name)
    var checkResult by remember { mutableStateOf<String?>(null) }
    var models by remember(provider) { mutableStateOf<List<String>>(emptyList()) }
    var confirmAuto by remember { mutableStateOf(false) }
    var selectors by remember(d.settings.selectorsOverride) { mutableStateOf(d.settings.selectorsOverride) }

    fun save() { vm.repo.update { it.copy(settings = s) } }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState())) {
        SectionTitle("Аккаунт hh.ru")
        OutlinedButton(onClick = openAccount) { Text("Войти / выйти") }

        SectionTitle("Модель ИИ")
        Chips(listOf(ProviderType.GEMINI to "Google Gemini", ProviderType.OPENAI_COMPAT to "OpenAI-совместимый"), provider) {
            s = s.copy(llm = s.llm.copy(provider = it, model = if (it == ProviderType.GEMINI) GeminiClient.DEFAULT_MODEL else "")); save()
        }
        if (provider == ProviderType.GEMINI) {
            Text("Ключ: aistudio.google.com → Get API key. По умолчанию модель ${GeminiClient.DEFAULT_MODEL}; другую можно выбрать из списка ниже.", style = MaterialTheme.typography.bodySmall)
        } else {
            Text("Пресеты адреса:", style = MaterialTheme.typography.bodySmall)
            Chips(PRESETS.map { it.second to it.first }, s.llm.baseUrl) { s = s.copy(llm = s.llm.copy(baseUrl = it)) }
            Field("Base URL", s.llm.baseUrl, { s = s.copy(llm = s.llm.copy(baseUrl = it.trim())) })
        }
        OutlinedTextField(
            value = key, onValueChange = { key = it },
            label = { Text(if (savedKey.isBlank()) "API-ключ" else "API-ключ (сохранён: ${maskKey(savedKey)})") },
            visualTransformation = PasswordVisualTransformation(), singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        )
        Field("Модель", s.llm.model, { s = s.copy(llm = s.llm.copy(model = it.trim())) })
        OutlinedButton(onClick = {
            if (key.isNotBlank()) { vm.repo.setApiKey(provider.name, key); key = "" }
            save(); vm.loadModels { models = it }
        }, enabled = busy == null) { Text("Загрузить список моделей") }
        if (models.isNotEmpty()) {
            Text("Выберите модель (${models.size}):", style = MaterialTheme.typography.labelMedium)
            Chips(models.map { it to it }, s.llm.model) { m -> s = s.copy(llm = s.llm.copy(model = m)); save() }
        }
        Field("Температура", s.llm.temperature.toString(), { v -> v.replace(',', '.').toDoubleOrNull()?.let { s = s.copy(llm = s.llm.copy(temperature = it.coerceIn(0.0, 1.5))) } })
        Field("Запросов в минуту", s.llm.requestsPerMinute.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(llm = s.llm.copy(requestsPerMinute = it.coerceIn(1, 120))) } }, number = true)
        Field("Дневной бюджет токенов", s.llm.dailyTokenBudget.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(llm = s.llm.copy(dailyTokenBudget = it)) } }, number = true)
        Field("Оценивать вакансий за запуск", s.maxEvaluatePerRun.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(maxEvaluatePerRun = it.coerceIn(1, 200)) } }, number = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (key.isNotBlank()) { vm.repo.setApiKey(provider.name, key); key = "" }
                save(); vm.toast("Сохранено")
            }) { Text("Сохранить") }
            OutlinedButton(onClick = {
                if (key.isNotBlank()) { vm.repo.setApiKey(provider.name, key); key = "" }
                save(); vm.checkKey { checkResult = it }
            }, enabled = busy == null) { Text("Проверить ключ") }
        }

        SectionTitle("Письма")
        SwitchRow("Писать письмо, даже если оно необязательно", s.writeLetterWhenOptional) { s = s.copy(writeLetterWhenOptional = it); save() }
        Field("Инструкция для писем", s.letterPrompt, { s = s.copy(letterPrompt = it) }, lines = 6)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { save(); vm.toast("Сохранено") }) { Text("Сохранить") }
            TextButton(onClick = { s = s.copy(letterPrompt = Prompts.LETTER_SYSTEM_DEFAULT); save() }) { Text("По умолчанию") }
        }

        SectionTitle("Отклики")
        Text("Вакансии с тестовым заданием или анкетой пропускаются всегда.", style = MaterialTheme.typography.bodySmall)
        SwitchRow("Откликаться на вакансии в других странах", s.relocationConfirm) { s = s.copy(relocationConfirm = it); save() }
        SwitchRow("Разрешить режим «Авто»", s.autoEnabled) { if (it) confirmAuto = true else { s = s.copy(autoEnabled = false); save() } }
        Field("Дневной лимит (макс. ${Limits.MAX_DAILY})", s.dailyLimit.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(dailyLimit = it.coerceIn(1, Limits.MAX_DAILY)) } }, number = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Пауза от, с", s.pauseMinSec.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(pauseMinSec = it.coerceIn(30, 900)) } }, number = true, modifier = Modifier.weight(1f))
            Field("до, с", s.pauseMaxSec.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(pauseMaxSec = it.coerceIn(30, 1800)) } }, number = true, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field("Тихие часы с", s.quietFrom.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(quietFrom = it.coerceIn(0, 23)) } }, number = true, modifier = Modifier.weight(1f))
            Field("до", s.quietTo.toString(), { v -> v.toIntOrNull()?.let { s = s.copy(quietTo = it.coerceIn(0, 23)) } }, number = true, modifier = Modifier.weight(1f))
        }
        Button(onClick = { save(); vm.toast("Сохранено") }) { Text("Сохранить") }

        SectionTitle("Селекторы hh.ru")
        Text("Если hh.ru поменял разметку, вставьте сюда исправленный JSON (формат — как assets/hh_selectors.json). Пусто — встроенные селекторы.", style = MaterialTheme.typography.bodySmall)
        Field("JSON селекторов", selectors, { selectors = it }, lines = 4)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                val ok = selectors.isBlank() || runCatching { Json.parseToJsonElement(selectors) }.isSuccess
                if (ok) { s = s.copy(selectorsOverride = selectors.trim()); save(); vm.toast("Селекторы сохранены") } else vm.toast("Некорректный JSON")
            }) { Text("Сохранить") }
            TextButton(onClick = { selectors = vm.repo.selectorsJson() }) { Text("Показать текущие") }
        }

        SectionTitle("Данные")
        TextButton(onClick = { vm.repo.clearAll(); vm.toast("Вакансии, оценки и журнал очищены") }) { Text("Очистить вакансии и журнал") }
        Text("Версия ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 12.dp))
    }

    checkResult?.let {
        AlertDialog(onDismissRequest = { checkResult = null }, confirmButton = { TextButton(onClick = { checkResult = null }) { Text("OK") } },
            title = { Text("Проверка ключа") }, text = { Text(it) })
    }
    if (confirmAuto) {
        AlertDialog(
            onDismissRequest = { confirmAuto = false },
            title = { Text("Режим «Авто»") },
            text = {
                Text("Правила hh.ru запрещают автоматизацию, аккаунт могут ограничить — риск на вас.\n\n" +
                    "В «Авто» приложение откликается само, но только при открытом экране сеанса, с паузами, дневным лимитом и тихими часами. " +
                    "При капче, тесте или незнакомом экране сеанс останавливается. Капчу приложение не обходит.")
            },
            confirmButton = { TextButton(onClick = { s = s.copy(autoEnabled = true); save(); confirmAuto = false }) { Text("Понимаю, включить") } },
            dismissButton = { TextButton(onClick = { confirmAuto = false }) { Text("Отмена") } },
        )
    }
}
