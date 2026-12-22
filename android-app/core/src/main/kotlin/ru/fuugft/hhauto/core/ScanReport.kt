package ru.fuugft.hhauto.core

import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Отчёты по найденным сканером вакансиям: сводка + таблица. */
object ScanReport {
    data class Stats(
        val count: Int,
        val withSalary: Int,
        val medianSalary: Long?,
        val p25: Long?, val p75: Long?,
        val medianResponses: Int?,
        val byExperience: List<Pair<String, Int>>,
        val bySalaryExp: List<Pair<String, Long>>,
        val byResponses: List<Pair<String, Int>>,
        val byFormat: List<Pair<String, Int>>,
        val topCompanies: List<Pair<String, Int>>,
        val byDay: List<Pair<String, Int>>,
    )

    /** Ориентир зарплаты: середина вилки, «от» или «до»; только рубли. */
    fun salaryPoint(v: Vacancy): Long? {
        if (v.currency !in setOf(null, "RUR", "RUB")) return null
        val f = v.salaryFrom; val t = v.salaryTo
        return when { f != null && t != null -> (f + t) / 2; else -> f ?: t }
    }

    private fun <T : Comparable<T>> pct(xs: List<T>, p: Double): T? = xs.sorted().let { if (it.isEmpty()) null else it[((it.size - 1) * p).toInt()] }

    fun stats(items: List<ScanItem>, tz: TimeZone = TimeZone.getDefault()): Stats {
        val vs = items.map { it.vacancy }
        val sal = vs.mapNotNull(::salaryPoint)
        val resp = vs.mapNotNull { it.totalResponses }
        val day = SimpleDateFormat("dd.MM", Locale.US).apply { timeZone = tz }
        val buckets = listOf(0 to 20, 20 to 50, 50 to 100, 100 to 200, 200 to 400, 400 to Int.MAX_VALUE)
        return Stats(
            count = vs.size,
            withSalary = sal.size,
            medianSalary = pct(sal, 0.5), p25 = pct(sal, 0.25), p75 = pct(sal, 0.75),
            medianResponses = pct(resp, 0.5),
            byExperience = EXPERIENCE.map { (k, ru) -> ru to vs.count { it.experience == k } }.filter { it.second > 0 },
            bySalaryExp = EXPERIENCE.mapNotNull { (k, ru) -> pct(vs.filter { it.experience == k }.mapNotNull(::salaryPoint), 0.5)?.let { ru to it } },
            byResponses = buckets.map { (a, b) -> (if (b == Int.MAX_VALUE) "$a+" else "$a–${b - 1}") to resp.count { it in a until b } },
            byFormat = WORK_FORMATS.map { (k, ru) -> ru to vs.count { k in it.workFormats } }.filter { it.second > 0 },
            topCompanies = vs.groupingBy { it.company.ifBlank { "—" } }.eachCount().entries.sortedByDescending { it.value }.take(15).map { it.key to it.value },
            byDay = vs.mapNotNull { it.publishedAt }.sortedDescending().groupBy { day.format(Date(it * 1000)) }.map { it.key to it.value.size },
        )
    }

    fun money(x: Long?): String = x?.let { "%,d ₽".format(Locale.US, it).replace(',', ' ') } ?: "—"
    private fun date(sec: Long?, tz: TimeZone, p: String = "dd.MM.yyyy HH:mm") =
        sec?.let { SimpleDateFormat(p, Locale.US).apply { timeZone = tz }.format(Date(it * 1000)) } ?: ""

    val COLUMNS = listOf("Вакансия", "Компания", "Зарплата", "Зарплата, ориентир ₽", "Откликов", "Опыт", "Формат", "Регион",
        "Опубликована", "Найдена", "Тест", "Письмо обяз.", "В откликах", "Специализация", "Ссылка")

    fun row(i: ScanItem, tz: TimeZone): List<Any?> {
        val v = i.vacancy
        return listOf(v.name, v.company, v.salaryText(), salaryPoint(v), v.totalResponses, EXPERIENCE[v.experience] ?: v.experience.orEmpty(),
            v.workFormats.mapNotNull { WORK_FORMATS[it] ?: it }.joinToString(", "), v.area, date(v.publishedAt, tz), date(i.firstSeen, tz),
            if (v.userTestPresent) "да" else "", if (v.letterRequired) "да" else "", if (i.sentAt > 0) "да" else "", i.spec, v.url)
    }

    // ---------------- CSV ----------------
    fun csv(items: List<ScanItem>, tz: TimeZone = TimeZone.getDefault()): String {
        fun esc(x: Any?): String = (x?.toString() ?: "").let { if (it.any { c -> c == ';' || c == '"' || c == '\n' }) "\"" + it.replace("\"", "\"\"") + "\"" else it }
        return "\uFEFF" + (listOf(COLUMNS) + items.map { row(it, tz) }).joinToString("\r\n") { r -> r.joinToString(";") { esc(it) } } + "\r\n"
    }

    // ---------------- HTML ----------------
    private fun h(s: String?) = (s ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun html(title: String, filters: String, items: List<ScanItem>, generatedAt: Long, tz: TimeZone = TimeZone.getDefault()): String {
        val s = stats(items, tz)
        fun bars(rows: List<Pair<String, Number>>, fmt: (Number) -> String = { it.toString() }): String {
            val max = rows.maxOfOrNull { it.second.toDouble() }?.takeIf { it > 0 } ?: 1.0
            return rows.joinToString("") { (k, n) ->
                "<div class=bar><span class=k>${h(k)}</span><span class=t><i style=\"width:${(n.toDouble() / max * 100).toInt()}%\"></i></span><span class=n>${fmt(n)}</span></div>"
            }
        }
        val trs = items.joinToString("") { i ->
            val v = i.vacancy
            val r = v.totalResponses
            val rc = when { r == null -> ""; r < 50 -> "lo"; r < 200 -> "mid"; else -> "hi" }
            "<tr><td><a href=\"${h(v.url)}\">${h(v.name)}</a>${if (v.userTestPresent) " <span class=tag>тест</span>" else ""}${if (i.sentAt > 0) " <span class=tag2>в откликах</span>" else ""}</td>" +
                "<td>${h(v.company)}</td><td class=num>${h(v.salaryText().ifBlank { "—" })}</td><td class=\"num $rc\">${r ?: "—"}</td>" +
                "<td class=nw>${h(EXPERIENCE[v.experience] ?: "")}</td><td>${h(v.area)}</td><td class=num>${date(v.publishedAt, tz, "dd.MM HH:mm")}</td></tr>"
        }
        return """<!DOCTYPE html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${h(title)}</title><style>
:root{--ink:#1d1d1f;--mute:#6e6e73;--line:#e5e5ea;--acc:#d6001c;--bg:#fafafa}
*{box-sizing:border-box}body{font:14px/1.45 -apple-system,Segoe UI,Roboto,Arial,sans-serif;color:var(--ink);background:var(--bg);margin:0;padding:24px}
.wrap{max-width:1100px;margin:auto}h1{font-size:24px;margin:0 0 4px}h2{font-size:16px;margin:0 0 12px}.sub{color:var(--mute);margin-bottom:20px}
.kpis{display:grid;grid-template-columns:repeat(auto-fit,minmax(170px,1fr));gap:12px;margin-bottom:16px}
.kpi,.card{background:#fff;border:1px solid var(--line);border-radius:12px;padding:14px 16px}.kpi b{display:block;font-size:22px}.kpi span{color:var(--mute);font-size:12px}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(320px,1fr));gap:12px;margin-bottom:16px}
.bar{display:grid;grid-template-columns:120px 1fr 90px;gap:8px;align-items:center;margin:5px 0;font-size:13px}.bar .k{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.bar .t{background:#f0f0f3;border-radius:4px;height:10px;overflow:hidden}.bar i{display:block;height:100%;background:var(--acc);border-radius:4px}.bar .n{text-align:right;font-variant-numeric:tabular-nums}
table{width:100%;border-collapse:collapse;background:#fff;border:1px solid var(--line);border-radius:12px;overflow:hidden}
th,td{padding:8px 10px;border-bottom:1px solid var(--line);text-align:left;vertical-align:top}th{background:#f5f5f7;font-size:12px;color:var(--mute);position:sticky;top:0}
td.num{text-align:right;white-space:nowrap;font-variant-numeric:tabular-nums}.nw{white-space:nowrap}a{color:#0055cc;text-decoration:none}a:hover{text-decoration:underline}
.lo{color:#1a7f37;font-weight:600}.mid{color:#9a6700}.hi{color:#cf222e}.tag,.tag2{font-size:11px;border-radius:6px;padding:1px 6px;background:#fff1e5;color:#9a3d00}.tag2{background:#e8f1ff;color:#0047b3}
@media print{body{background:#fff;padding:0}th{position:static}.card,.kpi{break-inside:avoid}}
</style></head><body><div class=wrap>
<h1>${h(title)}</h1><div class=sub>Сформирован ${date(generatedAt, tz)} · ${h(filters)} · источник: hh.ru</div>
<div class=kpis>
<div class=kpi><b>${s.count}</b><span>вакансий</span></div>
<div class=kpi><b>${s.withSalary}</b><span>с зарплатой (${if (s.count > 0) s.withSalary * 100 / s.count else 0}%)</span></div>
<div class=kpi><b>${money(s.medianSalary)}</b><span>медиана зарплаты · ${money(s.p25)} – ${money(s.p75)}</span></div>
<div class=kpi><b>${s.medianResponses ?: "—"}</b><span>медиана откликов на вакансию</span></div>
</div>
<div class=grid>
<div class=card><h2>Отклики конкурентов</h2>${bars(s.byResponses)}</div>
<div class=card><h2>Опыт</h2>${bars(s.byExperience)}</div>
<div class=card><h2>Медиана зарплаты по опыту</h2>${bars(s.bySalaryExp) { money(it.toLong()) }}</div>
<div class=card><h2>Формат работы</h2>${bars(s.byFormat)}</div>
<div class=card><h2>Компании с наибольшим числом вакансий</h2>${bars(s.topCompanies)}</div>
<div class=card><h2>Публикации по дням</h2>${bars(s.byDay)}</div>
</div>
<table><thead><tr><th>Вакансия</th><th>Компания</th><th>Зарплата</th><th>Откликов</th><th>Опыт</th><th>Регион</th><th>Опубл.</th></tr></thead><tbody>$trs</tbody></table>
</div></body></html>"""
    }

    // ---------------- XLSX (минимальный OOXML без библиотек) ----------------
    private fun x(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\t' || it == '\n' || it >= ' ' }

    private fun colName(i: Int): String { var n = i + 1; var s = ""; while (n > 0) { s = ('A' + (n - 1) % 26) + s; n = (n - 1) / 26 }; return s }

    private fun sheet(rows: List<List<Any?>>, widths: List<Int>, linkCol: Int? = null, filter: Boolean = true): String {
        val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        sb.append("""<sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>""")
        widths.forEachIndexed { i, w -> sb.append("""<col min="${i + 1}" max="${i + 1}" width="$w" customWidth="1"/>""") }
        sb.append("</cols><sheetData>")
        rows.forEachIndexed { r, row ->
            sb.append("""<row r="${r + 1}">""")
            row.forEachIndexed { c, v ->
                val ref = colName(c) + (r + 1)
                val style = if (r == 0) " s=\"1\"" else ""
                when {
                    v == null || v == "" -> {}
                    r > 0 && c == linkCol -> sb.append("""<c r="$ref" t="str" s="2"><f>HYPERLINK("${x(v.toString())}","${x(v.toString())}")</f><v>${x(v.toString())}</v></c>""")
                    v is Number -> sb.append("""<c r="$ref"$style${if (r > 0) " s=\"3\"" else ""}><v>$v</v></c>""")
                    else -> sb.append("""<c r="$ref" t="inlineStr"$style><is><t xml:space="preserve">${x(v.toString())}</t></is></c>""")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData>")
        if (filter && rows.size > 1) sb.append("""<autoFilter ref="A1:${colName(rows[0].size - 1)}${rows.size}"/>""")
        return sb.append("</worksheet>").toString()
    }

    fun xlsx(title: String, filters: String, items: List<ScanItem>, generatedAt: Long, tz: TimeZone = TimeZone.getDefault()): ByteArray {
        val s = stats(items, tz)
        val data = listOf(COLUMNS) + items.map { row(it, tz) }
        val summary = buildList<List<Any?>> {
            add(listOf("Показатель", "Значение"))
            add(listOf("Отчёт", title)); add(listOf("Сформирован", date(generatedAt, tz))); add(listOf("Фильтры", filters))
            add(listOf("Вакансий", s.count)); add(listOf("С зарплатой", s.withSalary))
            add(listOf("Медиана зарплаты, ₽", s.medianSalary)); add(listOf("25-й перцентиль, ₽", s.p25)); add(listOf("75-й перцентиль, ₽", s.p75))
            add(listOf("Медиана откликов", s.medianResponses))
            add(listOf("", "")); add(listOf("Отклики конкурентов", "")); s.byResponses.forEach { add(listOf(it.first, it.second)) }
            add(listOf("", "")); add(listOf("Опыт", "")); s.byExperience.forEach { add(listOf(it.first, it.second)) }
            add(listOf("", "")); add(listOf("Медиана зарплаты по опыту, ₽", "")); s.bySalaryExp.forEach { add(listOf(it.first, it.second)) }
            add(listOf("", "")); add(listOf("Компании", "")); s.topCompanies.forEach { add(listOf(it.first, it.second)) }
        }
        val files = linkedMapOf(
            "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""",
            "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""",
            "xl/workbook.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Вакансии" sheetId="1" r:id="rId1"/><sheet name="Сводка" sheetId="2" r:id="rId2"/></sheets><definedNames><definedName name="_xlnm._FilterDatabase" localSheetId="0" hidden="1">'Вакансии'!${'$'}A${'$'}1:${'$'}${colName(COLUMNS.size - 1)}${'$'}${data.size}</definedName></definedNames></workbook>""",
            "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/><Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""",
            "xl/styles.xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><numFmts count="1"><numFmt numFmtId="164" formatCode="#,##0"/></numFmts><fonts count="3"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font><font><u/><sz val="11"/><color rgb="FF0055CC"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFD6001C"/><bgColor indexed="64"/></patternFill></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="4"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/><xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1"/><xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>""",
            "xl/worksheets/sheet1.xml" to sheet(data, listOf(48, 30, 26, 14, 10, 12, 16, 18, 17, 17, 6, 8, 10, 22, 34), linkCol = COLUMNS.size - 1),
            "xl/worksheets/sheet2.xml" to sheet(summary, listOf(34, 50), filter = false),
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> files.forEach { (n, c) -> z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray(Charsets.UTF_8)); z.closeEntry() } }
        return out.toByteArray()
    }
}
