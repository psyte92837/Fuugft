package ru.fuugft.hhauto.ui

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import ru.fuugft.hhauto.core.EXPERIENCE
import ru.fuugft.hhauto.core.ScanItem
import ru.fuugft.hhauto.core.ScanReport
import ru.fuugft.hhauto.data.FileLog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ReportFormat(val title: String, val ext: String, val mime: String) {
    HTML("HTML — красивый отчёт для браузера", "html", "text/html"),
    PDF("PDF", "pdf", "application/pdf"),
    XLSX("Excel (XLSX)", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    CSV("CSV", "csv", "text/csv"),
}

object ScanExport {
    /** Сформировать файл отчёта в cacheDir/reports. */
    fun build(ctx: Context, format: ReportFormat, title: String, filters: String, items: List<ScanItem>): File {
        val now = System.currentTimeMillis() / 1000
        val dir = File(ctx.cacheDir, "reports").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val f = File(dir, "hh_scan_$stamp.${format.ext}")
        when (format) {
            ReportFormat.HTML -> f.writeText(ScanReport.html(title, filters, items, now))
            ReportFormat.CSV -> f.writeText(ScanReport.csv(items))
            ReportFormat.XLSX -> f.writeBytes(ScanReport.xlsx(title, filters, items, now))
            ReportFormat.PDF -> pdf(f, title, filters, items, now)
        }
        FileLog.w("SCAN", "отчёт ${format.name}: ${items.size} вакансий, ${f.length()} байт")
        return f
    }

    fun archiveDir(ctx: Context) = File(ctx.filesDir, "scan_archive").apply { mkdirs() }

    /** Сохранить отчёт (HTML + XLSX со всеми данными) в архив перед очисткой списка. */
    fun archive(ctx: Context, title: String, filters: String, spec: String, items: List<ScanItem>): ru.fuugft.hhauto.core.ScanArchive {
        val now = System.currentTimeMillis() / 1000
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val dir = archiveDir(ctx)
        val html = File(dir, "hh_scan_archive_$stamp.html").apply { writeText(ScanReport.html("$title — архив", filters, items, now)) }
        val xlsx = File(dir, "hh_scan_archive_$stamp.xlsx").apply { writeBytes(ScanReport.xlsx("$title — архив", filters, items, now)) }
        FileLog.w("SCAN", "архив: ${items.size} вакансий → ${html.name}, ${xlsx.name}")
        return ru.fuugft.hhauto.core.ScanArchive(now, items.size, spec, filters, listOf(html.name, xlsx.name))
    }

    fun archiveFile(ctx: Context, name: String) = File(archiveDir(ctx), name)

    fun formatOf(name: String) = ReportFormat.entries.firstOrNull { name.endsWith("." + it.ext) } ?: ReportFormat.HTML

    fun uri(ctx: Context, f: File) = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    /** Открыть в другом приложении (Chrome, просмотрщик PDF, Excel/Таблицы). false — подходящего приложения нет. */
    fun open(ctx: Context, f: File, format: ReportFormat): Boolean {
        val u = uri(ctx, f)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(u, format.mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        view.clipData = android.content.ClipData.newRawUri(f.name, u)
        return try {
            ctx.startActivity(Intent.createChooser(view, "Открыть ${f.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (e: android.content.ActivityNotFoundException) {
            FileLog.w("SCAN", "нет приложения для ${format.mime}"); false
        }
    }

    fun share(ctx: Context, f: File, format: ReportFormat) {
        val u = uri(ctx, f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = format.mime; putExtra(Intent.EXTRA_STREAM, u); putExtra(Intent.EXTRA_SUBJECT, f.name)
            clipData = android.content.ClipData.newRawUri(f.name, u)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Отчёт: ${f.name}"))
    }

    /** Записать файл туда, что пользователь выбрал в системном диалоге «Сохранить». */
    fun saveTo(ctx: Context, f: File, target: android.net.Uri) {
        ctx.contentResolver.openOutputStream(target)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
        FileLog.w("SCAN", "отчёт сохранён: ${f.name} → $target")
    }


    /** PDF A4 альбомный: сводка на первой странице, затем таблица. */
    private fun pdf(f: File, title: String, filters: String, items: List<ScanItem>, now: Long) {
        val W = 842; val H = 595; val M = 32f
        val doc = PdfDocument()
        val red = Color.rgb(0xD6, 0, 0x1C); val mute = Color.rgb(0x6E, 0x6E, 0x73); val line = Color.rgb(0xE5, 0xE5, 0xEA)
        fun p(size: Float, bold: Boolean = false, color: Int = Color.rgb(0x1D, 0x1D, 0x1F)) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; this.color = color; typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        }
        val h1 = p(18f, true); val h2 = p(11f, true); val body = p(8.5f); val small = p(7.5f, color = mute); val bar = Paint().apply { color = red }
        val grid = Paint().apply { color = line; strokeWidth = 0.6f }
        var n = 0
        var page: PdfDocument.Page? = null
        fun newPage(): android.graphics.Canvas { page?.let(doc::finishPage); page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++n).create()); return page!!.canvas.also { it.drawText("стр. $n", W - M - 30, H - 14f, small) } }
        fun fit(s: String, paint: TextPaint, w: Float) = TextUtils.ellipsize(s, paint, w, TextUtils.TruncateAt.END).toString()

        val st = ScanReport.stats(items)
        var c = newPage()
        var y = M + 14
        c.drawText(title, M, y, h1); y += 16
        val date = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.US).format(Date(now * 1000))
        c.drawText(fit("Сформирован $date · $filters · источник: hh.ru", small, W - 2 * M), M, y, small); y += 22
        val kpis = listOf("${st.count}" to "вакансий", "${st.withSalary}" to "с зарплатой", ScanReport.money(st.medianSalary) to "медиана зарплаты",
            "${st.medianResponses ?: "—"}" to "медиана откликов")
        val kw = (W - 2 * M) / kpis.size
        kpis.forEachIndexed { i, (v, k) -> c.drawText(v, M + i * kw, y, p(16f, true)); c.drawText(k, M + i * kw, y + 12, small) }
        y += 34
        val sections = listOf(
            "Отклики конкурентов" to st.byResponses.map { it.first to it.second.toLong() },
            "Опыт" to st.byExperience.map { it.first to it.second.toLong() },
            "Медиана зарплаты по опыту" to st.bySalaryExp,
            "Формат работы" to st.byFormat.map { it.first to it.second.toLong() },
            "Компании" to st.topCompanies.take(8).map { it.first to it.second.toLong() },
            "Публикации по дням" to st.byDay.take(8).map { it.first to it.second.toLong() },
        )
        val colW = (W - 2 * M) / 3
        sections.forEachIndexed { i, (name, rows) ->
            val x = M + (i % 3) * colW
            var yy = y + (i / 3) * 150f
            c.drawText(name, x, yy, h2); yy += 12
            val max = rows.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1
            rows.forEach { (k, v) ->
                c.drawText(fit(k, body, 80f), x, yy + 7, body)
                c.drawRect(x + 84, yy, x + 84 + (colW - 160) * v / max, yy + 7, bar)
                val t = if (name.startsWith("Медиана")) ScanReport.money(v) else v.toString()
                c.drawText(t, x + colW - 70, yy + 7, body); yy += 11
            }
        }
        // таблица
        val cols = listOf("Вакансия" to 270f, "Компания" to 150f, "Зарплата" to 120f, "Откл." to 40f, "Опыт" to 60f, "Регион" to 74f, "Опубл." to 64f)
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.US)
        fun header(): Float { c = newPage(); var x = M; cols.forEach { (t, w) -> c.drawText(t, x, M + 10, h2); x += w }; c.drawLine(M, M + 15, W - M, M + 15, grid); return M + 28 }
        y = header()
        items.forEach { i ->
            if (y > H - 30) y = header()
            val v = i.vacancy
            val cells = listOf(v.name, v.company, v.salaryText().ifBlank { "—" }, v.totalResponses?.toString() ?: "—",
                EXPERIENCE[v.experience] ?: "", v.area, v.publishedAt?.let { fmt.format(Date(it * 1000)) } ?: "")
            var x = M
            cells.forEachIndexed { k, s -> c.drawText(fit(s, body, cols[k].second - 6), x, y, body); x += cols[k].second }
            c.drawText(v.url, M, y + 9, small)
            c.drawLine(M, y + 13, W - M, y + 13, grid)
            y += 24
        }
        page?.let(doc::finishPage)
        f.outputStream().use(doc::writeTo)
        doc.close()
    }
}

/** Системный диалог «Сохранить как» с именем и типом файла (CreateDocument с фиксированным типом не подходит для разных форматов). */
class CreateDocumentFor : androidx.activity.result.contract.ActivityResultContract<Pair<String, String>, android.net.Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>) =
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(input.second).putExtra(Intent.EXTRA_TITLE, input.first)
    override fun parseResult(resultCode: Int, intent: Intent?) = if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}
