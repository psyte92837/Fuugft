package ru.fuugft.hhauto.ui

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.core.Prompts
import ru.fuugft.hhauto.core.SearchProfile
import java.util.UUID

@Composable
fun ProfilesScreen(vm: MainVm) {
    val d by vm.data.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SearchProfile?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Button(onClick = {
            editing = SearchProfile(id = UUID.randomUUID().toString(), name = "Новый профиль", text = "",
                resumeHashes = d.resumes.map { it.hash })
        }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Добавить профиль") }
        LazyColumn {
            items(d.profiles, key = { it.id }) { p ->
                InfoCard {
                    Text(p.name + if (!p.enabled) " (выкл.)" else "", fontWeight = FontWeight.SemiBold)
                    Text("«${p.text}» · ${p.workFormat.ifBlank { "любой формат" }} · опыт: ${if (p.experience.isBlank()) "любой" else Prompts.experienceRu(p.experience)}", style = MaterialTheme.typography.bodySmall)
                    Text("Порог ${p.scoreThreshold} · до ${p.maxResponses} откликов · не старше ${p.maxAgeDays} дн. · страниц ${p.pages}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { editing = p }) { Text("Изменить") }
                        TextButton(onClick = { vm.repo.update { it.copy(profiles = it.profiles.filter { x -> x.id != p.id }) } }) { Text("Удалить") }
                    }
                }
            }
        }
    }

    editing?.let { p0 ->
        var p by remember(p0.id) { mutableStateOf(p0) }
        var minSalary by remember(p0.id) { mutableStateOf(p0.minSalary?.toString().orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Поисковый профиль") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Field("Название", p.name, { p = p.copy(name = it) })
                    Field("Поисковый запрос hh.ru", p.text, { p = p.copy(text = it) })
                    Field("Регион (код hh.ru, 113 — Россия)", p.area, { p = p.copy(area = it.filter(Char::isDigit)) }, number = true)
                    Text("Формат работы", style = MaterialTheme.typography.labelMedium)
                    Chips(listOf("REMOTE" to "Удалённо", "HYBRID" to "Гибрид", "ON_SITE" to "Офис", "" to "Любой"), p.workFormat) { p = p.copy(workFormat = it) }
                    Text("Опыт", style = MaterialTheme.typography.labelMedium)
                    Chips(listOf("" to "Любой", "noExperience" to "Без опыта", "between1And3" to "1–3", "between3And6" to "3–6", "moreThan6" to "6+"), p.experience) { p = p.copy(experience = it) }
                    Field("Мин. зарплата, ₽", minSalary, { minSalary = it.filter(Char::isDigit) }, number = true)
                    SwitchRow("Только с указанной зарплатой", p.onlyWithSalary) { p = p.copy(onlyWithSalary = it) }
                    Field("Исключающие слова (через запятую)", p.excludeWords.joinToString(", "), { p = p.copy(excludeWords = it.split(',').map(String::trim).filter(String::isNotEmpty)) })
                    Field("Чёрный список работодателей (через запятую)", p.blacklistEmployers.joinToString(", "), { p = p.copy(blacklistEmployers = it.split(',').map(String::trim).filter(String::isNotEmpty)) })
                    Field("Макс. откликов конкурентов", p.maxResponses.toString(), { p = p.copy(maxResponses = it.toIntOrNull() ?: p.maxResponses) }, number = true)
                    Field("Макс. возраст вакансии, дней", p.maxAgeDays.toString(), { p = p.copy(maxAgeDays = (it.toIntOrNull() ?: p.maxAgeDays).coerceIn(1, 30)) }, number = true)
                    Field("Порог оценки ИИ (0–100)", p.scoreThreshold.toString(), { p = p.copy(scoreThreshold = (it.toIntOrNull() ?: p.scoreThreshold).coerceIn(0, 100)) }, number = true)
                    Field("Страниц выдачи (по 50)", p.pages.toString(), { p = p.copy(pages = (it.toIntOrNull() ?: p.pages).coerceIn(1, 20)) }, number = true)
                    SwitchRow("Профиль включён", p.enabled) { p = p.copy(enabled = it) }
                    Text("Резюме для оценки", style = MaterialTheme.typography.labelMedium)
                    val d2 = vm.data.value
                    if (d2.resumes.isEmpty()) Text("Сначала загрузите резюме", style = MaterialTheme.typography.bodySmall)
                    d2.resumes.forEach { r ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Checkbox(checked = r.hash in p.resumeHashes, onCheckedChange = { c ->
                                p = p.copy(resumeHashes = if (c) p.resumeHashes + r.hash else p.resumeHashes - r.hash)
                            })
                            Text(r.title)
                        }
                    }
                    Text("Вакансии с тестовым заданием пропускаются всегда.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val saved = p.copy(minSalary = minSalary.toLongOrNull())
                    vm.repo.update { d -> d.copy(profiles = d.profiles.filter { it.id != saved.id } + saved) }
                    editing = null
                }, enabled = p.text.isNotBlank()) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Отмена") } },
        )
    }
}
