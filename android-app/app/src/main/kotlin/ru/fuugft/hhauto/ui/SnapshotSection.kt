package ru.fuugft.hhauto.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.data.FileLog
import ru.fuugft.hhauto.work.Snapshot

/** «Снимок страниц hh.ru»: разметка, данные и скрипты основных страниц в один ZIP. */
@Composable
fun SnapshotSection(app: App) {
    val ctx = LocalContext.current
    var account by rememberSaveable { mutableStateOf(true) }
    var scripts by rememberSaveable { mutableStateOf(true) }
    val file by app.snapshotFile.collectAsStateWithLifecycle()
    val busy by app.jobs.busy.collectAsStateWithLifecycle()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val f = app.snapshotFile.value
        if (uri != null && f != null) {
            runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } } }
                .onSuccess { FileLog.w("SNAP", "сохранён: $uri"); app.jobs.toast("Снимок сохранён") }
                .onFailure { app.jobs.toast("Не удалось сохранить: ${it.message}") }
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text("Снимок страниц hh.ru", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
        Text(
            "На случай, если hh.ru поменяет разметку. Приложение откроет главную, поиск, карточку вакансии, страницу работодателя" +
                " и (по желанию) страницы аккаунта и сохранит готовую разметку, исходный HTML, встроенные данные, список скриптов, все data-qa, кнопки, формы" +
                " и проверку селекторов приложения. Ничего не нажимается и не отправляется. Займёт 1–3 минуты.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(Modifier.fillMaxWidth().clickable { account = !account }, verticalAlignment = Alignment.CenterVertically) {
            Text("Страницы аккаунта: форма отклика, мои резюме, отклики", Modifier.weight(1f)); Switch(account, { account = it })
        }
        if (account) Text("Содержат ваши личные данные. Токены, e-mail и телефоны заменяются заглушками по возможности; не публикуйте снимок.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        Row(Modifier.fillMaxWidth().clickable { scripts = !scripts }, verticalAlignment = Alignment.CenterVertically) {
            Text("Файлы скриптов hh.ru (≈10 МБ, в архиве меньше)", Modifier.weight(1f)); Switch(scripts, { scripts = it })
        }
        Button(enabled = busy == null, onClick = {
            app.jobs.launch("Снимок страниц hh.ru") { progress ->
                val f = Snapshot.take(app, Snapshot.Options(account, scripts), progress)
                app.snapshotFile.value = f
                "Снимок готов: ${f.name}, ${f.length() / 1024} КБ. Сохраните его в «Настройках» → «Снимок страниц hh.ru»."
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Сделать снимок") }
        file?.takeIf { it.exists() }?.let { f ->
            Text("${f.name} · ${f.length() / 1024} КБ", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { save.launch(f.name) }) { Text("Сохранить на устройство") }
                OutlinedButton(onClick = {
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, f.name)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Снимок страниц hh.ru"))
                }) { Text("Поделиться") }
            }
        }
    }
}
