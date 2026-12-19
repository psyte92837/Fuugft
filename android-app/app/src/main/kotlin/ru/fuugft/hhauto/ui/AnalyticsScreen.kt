package ru.fuugft.hhauto.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.fuugft.hhauto.core.Analytics
import ru.fuugft.hhauto.core.ApplyStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun statusRu(s: ApplyStatus) = when (s) {
    ApplyStatus.QUEUED -> "в очереди"
    ApplyStatus.SENT -> "отправлено"
    ApplyStatus.ALREADY_APPLIED -> "уже откликался"
    ApplyStatus.SKIPPED_TEST -> "пропущено: тест"
    ApplyStatus.SKIPPED_RELOCATION -> "пропущено: другая страна"
    ApplyStatus.SKIPPED_FILTER -> "отсеяно фильтром"
    ApplyStatus.SKIPPED_BY_USER -> "пропущено вами"
    ApplyStatus.EXTERNAL -> "отклик на сайте работодателя"
    ApplyStatus.CAPTCHA -> "капча"
    ApplyStatus.FAILED -> "ошибка / неизвестный экран"
}

@Composable
private fun Bar(label: String, value: Int, max: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(150.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1)
        Box(Modifier.weight(1f).height(14.dp)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(if (max == 0) 0f else value.toFloat() / max).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)))
        }
        Text(" $value", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun AnalyticsScreen(vm: MainVm) {
    val d by vm.data.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val r = remember(d) { Analytics.build(d.vacancies.values, d.evaluations.values, d.applications, System.currentTimeMillis() / 1000) }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState())) {
        SectionTitle("Мои отклики")
        InfoCard {
            val sent = r.statusCounts[ApplyStatus.SENT] ?: 0
            Text("Отправлено: $sent · в очереди: ${vm.queue(d).size} · оценено ИИ: ${d.evaluations.size}")
            Text("Токенов ИИ сегодня: ${vm.repo.tokensToday()}", style = MaterialTheme.typography.bodySmall)
            val mx = r.statusCounts.values.maxOrNull() ?: 0
            r.statusCounts.entries.sortedByDescending { it.value }.forEach { (s, n) -> Bar(statusRu(s), n, mx) }
            Text("Статусы ответов работодателей смотрите в «Откликах» на hh.ru.", style = MaterialTheme.typography.bodySmall)
        }
        if (r.sentByDay.isNotEmpty()) {
            SectionTitle("Отправлено по дням")
            InfoCard {
                val mx = r.sentByDay.values.maxOrNull() ?: 0
                r.sentByDay.entries.toList().takeLast(30).forEach { (day, n) -> Bar(day, n, mx) }
            }
        }
        if (r.scoreBuckets.isNotEmpty()) {
            SectionTitle("Оценки ИИ")
            InfoCard {
                val mx = r.scoreBuckets.values.maxOrNull() ?: 0
                listOf("80–100", "70–79", "50–69", "0–49").forEach { b -> Bar(b, r.scoreBuckets[b] ?: 0, mx) }
            }
        }

        SectionTitle("Рынок (собранные вакансии)")
        InfoCard {
            Text("Вакансий: ${r.vacancies} · с зарплатой: ${r.withSalary}")
            Text("Зарплата на руки: медиана ${fmtRub(r.salaryMedianRub)} (25–75%: ${fmtRub(r.salaryP25Rub)} – ${fmtRub(r.salaryP75Rub)})")
            r.salaryByExperience.forEach { (e, m) -> Text("  опыт $e: ${fmtRub(m)}", style = MaterialTheme.typography.bodySmall) }
            Text("Откликов на вакансию (медиана): ${r.responsesMedian ?: "—"} · в день: ${r.responsesPerDayMedian?.let { "%.1f".format(it) } ?: "—"}")
            Text("Без опыта или 1–3 года: ${"%.0f".format(r.shareJuniorFriendly * 100)}% · с тестом: ${"%.0f".format(r.shareWithTest * 100)}%")
        }
        if (r.topSkills.isNotEmpty()) {
            SectionTitle("Топ навыков в вакансиях")
            InfoCard { val mx = r.topSkills.first().second; r.topSkills.forEach { (s, n) -> Bar(s, n, mx) } }
        }
        if (r.topMissingSkills.isNotEmpty()) {
            SectionTitle("Чего вам не хватает (по оценкам ИИ)")
            InfoCard { val mx = r.topMissingSkills.first().second; r.topMissingSkills.forEach { (s, n) -> Bar(s, n, mx) } }
        }
        if (r.topEmployers.isNotEmpty()) {
            SectionTitle("Работодатели")
            InfoCard { val mx = r.topEmployers.first().second; r.topEmployers.forEach { (s, n) -> Bar(s, n, mx) } }
        }

        SectionTitle("Журнал")
        OutlinedButton(onClick = {
            val f = vm.repo.exportCsv()
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
            ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, "Экспорт откликов"))
        }) { Text("Экспорт откликов в CSV") }
        val fmt = remember { SimpleDateFormat("dd.MM HH:mm", Locale.US) }
        d.applications.takeLast(60).reversed().forEach { a ->
            val v = d.vacancies[a.vacancyId]
            Text("${fmt.format(Date(a.at * 1000))} · ${statusRu(a.status)} · ${v?.name ?: a.vacancyId}" + (a.reason?.let { " — $it" } ?: ""),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp))
        }
        SectionTitle("События")
        d.log.takeLast(50).reversed().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}
