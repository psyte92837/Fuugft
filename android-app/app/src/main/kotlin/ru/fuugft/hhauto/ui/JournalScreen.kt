package ru.fuugft.hhauto.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.ru
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

@Composable
fun JournalScreen(app: App) {
    val d by app.repo.data.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val fmt = remember { SimpleDateFormat("dd.MM HH:mm", Locale.US) }
    val dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val today = d.journal.filter { it.at >= dayStart }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        Text("Сегодня: отправлено ${today.count { it.status == ApplyStatus.SENT }}, пропущено ${today.count { it.status != ApplyStatus.SENT }}",
            Modifier.padding(top = 10.dp), fontWeight = FontWeight.SemiBold)
        Text("Всего в журнале: ${d.journal.size} · отправлено ${d.journal.count { it.status == ApplyStatus.SENT }}", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val f = app.repo.exportCsv()
                val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }, "Экспорт журнала"))
            }, enabled = d.journal.isNotEmpty()) { Text("Экспорт CSV") }
            Button(onClick = { shareLogs(ctx) }) { Text("Выгрузить логи") }
            TextButton(onClick = { app.repo.update { it.copy(journal = emptyList(), log = emptyList()) }; ru.fuugft.hhauto.data.FileLog.clear() }) { Text("Очистить") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            items(d.journal.reversed(), key = { it.vacancyId + "_" + it.at }) { a ->
                Column(Modifier.fillMaxWidth().clickable {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://hh.ru/vacancy/${a.vacancyId}")))
                }.padding(vertical = 6.dp)) {
                    Text(a.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text("${fmt.format(Date(a.at * 1000))} · ${a.company}", style = MaterialTheme.typography.bodySmall)
                    Text(a.status.ru() + if (a.withLetter) " · с письмом" else "", style = MaterialTheme.typography.labelMedium,
                        color = if (a.status == ApplyStatus.SENT) Color(0xFF1B8A3A) else MaterialTheme.colorScheme.error)
                    a.detail?.takeIf { a.status == ApplyStatus.FAILED }?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3) }
                }
                HorizontalDivider()
            }
            if (d.log.isNotEmpty()) {
                item { Text("События", Modifier.padding(top = 12.dp), fontWeight = FontWeight.SemiBold) }
                items(d.log.takeLast(40).reversed()) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
    }
}


/** Отправить файл логов (Telegram, почта, «Сохранить в файлы» и т.п.). */
fun shareLogs(ctx: android.content.Context) {
    val f = ru.fuugft.hhauto.data.FileLog.export(ctx)
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, f.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, "Выгрузить логи"))
}
