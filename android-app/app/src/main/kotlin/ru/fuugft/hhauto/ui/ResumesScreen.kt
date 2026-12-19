package ru.fuugft.hhauto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.core.Resume

@Composable
fun ResumesScreen(vm: MainVm, openAccount: () -> Unit) {
    val d by vm.data.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var facts by remember { mutableStateOf(d.settings.facts) }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.importResumes() }, enabled = busy == null) { Text("Загрузить с hh.ru") }
            OutlinedButton(onClick = openAccount) { Text("Аккаунт") }
        }
        Text("Текст резюме можно поправить: ИИ видит только его и «Факты о себе».", style = MaterialTheme.typography.bodySmall)
        d.resumes.forEach { r -> ResumeCard(vm, r) }
        TextButton(onClick = {
            vm.repo.update { it.copy(resumes = it.resumes + Resume("manual-${System.currentTimeMillis()}", "Резюме (вручную)")) }
        }) { Text("Добавить резюме вручную") }
        SectionTitle("Факты о себе")
        Text("Дополнения, которые можно использовать в письмах (достижения, проекты, ссылки).", style = MaterialTheme.typography.bodySmall)
        Field("Факты о себе", facts, { facts = it }, lines = 4)
        Button(onClick = { vm.repo.update { it.copy(settings = it.settings.copy(facts = facts)) }; vm.toast("Сохранено") }) { Text("Сохранить факты") }
    }
}

@Composable
private fun ResumeCard(vm: MainVm, r: Resume) {
    var title by remember(r.hash) { mutableStateOf(r.title) }
    var text by remember(r.hash, r.text) { mutableStateOf(r.text) }
    var open by remember { mutableStateOf(false) }
    InfoCard {
        Text(r.title, fontWeight = FontWeight.SemiBold)
        Text("${r.text.length} знаков · ${if (r.hash.startsWith("manual")) "вручную" else "hh.ru/resume/" + r.hash.take(8) + "…"}", style = MaterialTheme.typography.bodySmall)
        if (open) {
            Field("Название", title, { title = it })
            Field("Текст резюме", text, { text = it }, lines = 10)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = {
                    vm.repo.update { d -> d.copy(resumes = d.resumes.map { if (it.hash == r.hash) it.copy(title = title, text = text) else it }) }
                    open = false
                }) { Text("Сохранить") }
                TextButton(onClick = { vm.repo.update { d -> d.copy(resumes = d.resumes.filter { it.hash != r.hash }) } }) { Text("Удалить") }
            }
        } else {
            TextButton(onClick = { open = true }) { Text("Открыть / изменить") }
        }
    }
}
