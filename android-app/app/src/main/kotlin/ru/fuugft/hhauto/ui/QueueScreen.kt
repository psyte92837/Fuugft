package ru.fuugft.hhauto.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun QueueScreen(vm: MainVm, openSession: () -> Unit, openAccount: () -> Unit) {
    val d by vm.data.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val items = vm.queue(d)
    var letterFor by remember { mutableStateOf<QueueItem?>(null) }
    val ctx = LocalContext.current

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.collectAll() }, enabled = busy == null, modifier = Modifier.weight(1f)) { Text("Собрать и оценить") }
            Button(onClick = openSession, enabled = items.isNotEmpty() && busy == null, modifier = Modifier.weight(1f)) { Text("Откликаться (${items.size})") }
        }
        val keyOk = vm.hasApiKey()
        val loginOk = d.settings.hhLoggedIn
        val resumesOk = d.resumes.any { it.text.isNotBlank() }
        val profileOk = d.profiles.any { it.enabled }
        if (!(keyOk && loginOk && resumesOk && profileOk)) {
            InfoCard {
                Text("Подготовка — осталось ${listOf(keyOk, loginOk, resumesOk, profileOk).count { !it }} шаг(а)", fontWeight = FontWeight.SemiBold)
                StepRow(keyOk, "Ключ ИИ", "Настройки → Модель ИИ → ключ → «Сохранить»", null, null)
                StepRow(loginOk, "Вход в hh.ru", "Войдите, затем нажмите «Готово»", "Войти", openAccount)
                StepRow(resumesOk, "Резюме (${d.resumes.size})", "Загрузить список и текст резюме с hh.ru", "Загрузить", { vm.importResumes() }.takeIf { busy == null })
                StepRow(profileOk, "Поисковый профиль", "Что искать: запрос, удалёнка, опыт, порог", "Создать", { vm.createProfileFromResumes() }.takeIf { resumesOk })
                Text("Затем нажмите «Собрать и оценить» вверху.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (items.isEmpty() && d.resumes.isNotEmpty() && d.profiles.isNotEmpty()) {
            Text("Очередь пуста. Нажмите «Собрать и оценить».", Modifier.padding(8.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(items, key = { it.vacancy.id }) { q ->
                InfoCard {
                    Text("${q.eval.score} · ${q.vacancy.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(vacancyMeta(q.vacancy), style = MaterialTheme.typography.bodySmall)
                    if (q.eval.reason.isNotBlank()) Text(q.eval.reason, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    if (q.eval.missingSkills.isNotEmpty()) Text("Не хватает: " + q.eval.missingSkills.joinToString(), style = MaterialTheme.typography.bodySmall)
                    if (q.eval.redFlags.isNotEmpty()) Text("Внимание: " + q.eval.redFlags.joinToString(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    val letter = d.letters[q.vacancy.id]
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OutlinedButton(onClick = { letterFor = q }) { Text(if (letter == null) "Письмо" else "Письмо ✓") }
                        OutlinedButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(q.vacancy.url))) }) { Text("Открыть") }
                        TextButton(onClick = { vm.skip(q.vacancy) }) { Text("Пропустить") }
                    }
                }
            }
        }
    }

    letterFor?.let { q ->
        var text by remember(q.vacancy.id, d.letters[q.vacancy.id]) { mutableStateOf(d.letters[q.vacancy.id].orEmpty()) }
        AlertDialog(
            onDismissRequest = { letterFor = null },
            title = { Text("Письмо: ${q.vacancy.name}", style = MaterialTheme.typography.titleSmall) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Field("Текст письма", text, { text = it }, lines = 8)
                    Text("${text.length} знаков", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.generateLetter(q.vacancy, q.eval) }, enabled = busy == null) {
                        Text(if (text.isBlank()) "Сгенерировать ИИ" else "Сгенерировать заново")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.repo.update { it.copy(letters = it.letters + (q.vacancy.id to text)) }
                    letterFor = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { letterFor = null }) { Text("Закрыть") } },
        )
    }
}


@Composable
private fun StepRow(done: Boolean, title: String, hint: String, action: String?, onAction: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(if (done) "✅" else "⬜", Modifier.padding(end = 8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (!done) Text(hint, style = MaterialTheme.typography.bodySmall)
        }
        if (!done && action != null) OutlinedButton(onClick = { onAction?.invoke() }, enabled = onAction != null) { Text(action) }
    }
}
