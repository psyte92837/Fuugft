package ru.fuugft.hhauto.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.data.MAIN
import ru.fuugft.hhauto.data.Profile
import ru.fuugft.hhauto.data.WebProfiles

private sealed interface NameDialog {
    data object Add : NameDialog
    data class Rename(val p: Profile) : NameDialog
    data class Delete(val p: Profile) : NameDialog
}

/** Строка выбора аккаунта: переключение, добавление, переименование, удаление профилей. */
@Composable
fun ProfileBar(app: App) {
    val ps by app.profiles.state.collectAsStateWithLifecycle()
    val busy by app.jobs.busy.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<NameDialog?>(null) }

    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Аккаунт:", style = MaterialTheme.typography.bodySmall)
        Box {
            TextButton(onClick = { menu = true }, enabled = busy == null) {
                Text(ps.active.name + " ▾", fontWeight = FontWeight.SemiBold)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                ps.list.forEach { p ->
                    DropdownMenuItem(
                        text = { Text((if (p.id == ps.activeId) "✓ " else "    ") + p.name) },
                        onClick = {
                            menu = false
                            if (app.switchProfile(p.id) && p.id != ps.activeId)
                                app.jobs.toast("Аккаунт «${p.name}». Если ещё не входили — войдите в hh.ru на вкладке «Поиск» и загрузите резюме в «Настройках».")
                        },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("+ Добавить аккаунт") }, onClick = {
                    menu = false
                    if (!WebProfiles.supported()) app.jobs.toast("Для отдельных входов нужен новее Android System WebView. Обновите его в Google Play.")
                    else dialog = NameDialog.Add
                })
                DropdownMenuItem(text = { Text("Переименовать «${ps.active.name}»") }, onClick = { menu = false; dialog = NameDialog.Rename(ps.active) })
                ps.list.filter { it.id != MAIN && it.id != ps.activeId }.forEach { p ->
                    DropdownMenuItem(text = { Text("Удалить «${p.name}»") }, onClick = { menu = false; dialog = NameDialog.Delete(p) })
                }
            }
        }
    }

    when (val d = dialog) {
        null -> {}
        is NameDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Удалить «${d.p.name}»?") },
            text = { Text("Удалятся вход в hh.ru, настройки, список и журнал этого аккаунта в приложении. На hh.ru ничего не меняется.") },
            confirmButton = { TextButton(onClick = { app.deleteProfile(d.p.id); dialog = null }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Отмена") } },
        )
        else -> {
            var name by remember(d) { mutableStateOf(if (d is NameDialog.Rename) d.p.name else "") }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(if (d is NameDialog.Add) "Новый аккаунт" else "Переименовать") },
                text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Название, например «Анна»") }) },
                confirmButton = {
                    TextButton(onClick = {
                        if (d is NameDialog.Rename) app.profiles.rename(d.p.id, name)
                        else {
                            val p = app.profiles.add(name)
                            if (app.switchProfile(p.id)) app.jobs.toast("Аккаунт «${p.name}» создан. Войдите в hh.ru на вкладке «Поиск», затем загрузите резюме в «Настройках».")
                        }
                        dialog = null
                    }) { Text("Готово") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Отмена") } },
            )
        }
    }
}
