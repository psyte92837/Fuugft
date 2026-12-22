package ru.fuugft.hhauto.work

import android.content.Context
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.BuildConfig
import ru.fuugft.hhauto.core.HhParser
import ru.fuugft.hhauto.core.Redact
import ru.fuugft.hhauto.data.FileLog
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Снимок страниц hh.ru для диагностики: если сайт поменяет разметку, по снимку видно, что именно изменилось.
 * Страницы открываются в скрытом браузере под входом активного аккаунта; ничего не нажимается и не отправляется.
 */
object Snapshot {
    data class Options(val accountPages: Boolean = true, val scripts: Boolean = true)

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private const val CHUNK = 400_000
    private const val SCRIPTS_MAX = 40L * 1024 * 1024

    fun dir(ctx: Context) = File(ctx.cacheDir, "snapshots")

    suspend fun take(app: App, opt: Options, progress: (String) -> Unit): File {
        val js = app.assets.open("hh_snapshot.js").bufferedReader().use { it.readText() }
        val selectors = app.repo.selectorsJson()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val out = File(dir(app).apply { mkdirs(); listFiles()?.forEach { it.delete() } }, "hh_snapshot_$stamp.zip")
        val summary = StringBuilder()
        summary.appendLine("Снимок страниц hh.ru — ${SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.US).format(Date())}")
        summary.appendLine(FileLog.deviceInfo(app))
        summary.appendLine("Аккаунт в приложении: ${app.profiles.state.value.list.firstOrNull { it.id == app.profiles.activeId }?.name ?: app.profiles.activeId}")
        summary.appendLine("Страницы аккаунта: ${if (opt.accountPages) "да" else "нет"}; файлы скриптов: ${if (opt.scripts) "да" else "нет"}")
        summary.appendLine("Токены _xsrf, e-mail и телефоны заменены заглушками по возможности; значения cookie не сохраняются. В страницах аккаунта могут остаться личные данные — не публикуйте снимок.")
        summary.appendLine()
        val scriptUrls = linkedSetOf<String>()
        FileLog.w("SNAP", "старт: $opt")

        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun put(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray(Charsets.UTF_8)); zip.closeEntry() }

            suspend fun page(n: Int, name: String, url: String, extraGet: String? = null): JsonObject? {
                progress("Снимок: $name")
                val folder = "%02d_%s/".format(n, name)
                val r = app.loader.load(url, "document.title||'(без заголовка)'", timeoutMs = 45_000, waitMs = 3_000)
                delay(2_500) // дать странице дорисоваться
                val extra = extraGet?.let { "{get:" + JsonPrimitive(it) + "}" } ?: "null"
                val started = app.loader.eval(js + "\n;hhSnapshot($selectors, $extra)", 15_000)
                var len = 0
                for (i in 0 until 90) {
                    len = app.loader.eval("window.__hhSnapDone?String(window.__hhSnap.length):''")?.toIntOrNull() ?: 0
                    if (len > 0) break
                    delay(500)
                }
                if (len == 0) {
                    summary.appendLine("$folder $url → снимок не получен (страница: ${r.finalUrl}; запуск: $started)")
                    FileLog.w("SNAP", "$name: снимок не получен, ${r.finalUrl}")
                    return null
                }
                val sb = StringBuilder(len)
                var i = 0
                while (i < len) {
                    val part = app.loader.eval("window.__hhSnap.substr($i,$CHUNK)", 20_000) ?: break
                    if (part.isEmpty()) break
                    sb.append(part); i += part.length
                }
                app.loader.eval("window.__hhSnap='';1")
                val o = runCatching { json.parseToJsonElement(sb.toString()) as JsonObject }.getOrNull()
                if (o == null) { summary.appendLine("$folder $url → не удалось разобрать снимок (${sb.length} из $len симв.)"); return null }
                fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                str("rendered")?.let { put(folder + "rendered.html", Redact.text(it)) }
                str("source")?.let { put(folder + "source.html", Redact.text(it)) }
                str("state")?.let { st ->
                    val pretty = runCatching { json.encodeToString(JsonElement.serializer(), json.parseToJsonElement(st)) }.getOrDefault(st)
                    put(folder + "state.json", Redact.text(pretty))
                }
                (o["extraGet"] as? JsonObject)?.let { put(folder + "extra_get.json", Redact.text(json.encodeToString(JsonElement.serializer(), it))) }
                val meta = JsonObject(o.filterKeys { it !in setOf("rendered", "source", "state", "extraGet") })
                put(folder + "summary.json", Redact.text(json.encodeToString(JsonElement.serializer(), meta)))
                (o["scripts"] as? JsonArray)?.forEach { s -> ((s as? JsonObject)?.get("src") as? JsonPrimitive)?.contentOrNull?.let(scriptUrls::add) }
                val qa = (o["dataQa"] as? JsonObject)?.size ?: 0
                val errs = (o["errors"] as? JsonArray)?.size ?: 0
                summary.appendLine("$folder $url → ${str("url")} · «${str("title")}» · data-qa: $qa · скриптов: ${(o["scripts"] as? JsonArray)?.size ?: 0} · ошибок: $errs")
                (o["selectors"] as? JsonObject)?.forEach { (k, v) ->
                    val found = (v as? JsonArray)?.sumOf { ((it as? JsonObject)?.get("count") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0 } ?: 0
                    if (found > 0) summary.appendLine("    селектор $k: найдено $found")
                }
                FileLog.w("SNAP", "$name: ${str("url")}, ${sb.length} симв., data-qa $qa")
                return o
            }

            var n = 0
            page(++n, "main", "https://hh.ru/")
            val searchUrl = app.repo.data.value.listSearchUrl ?: "https://hh.ru/search/vacancy?text=%D0%BF%D1%80%D0%BE%D0%B3%D1%80%D0%B0%D0%BC%D0%BC%D0%B8%D1%81%D1%82&area=113&work_format=REMOTE"
            val search = page(++n, "search", searchUrl)
            val first = (search?.get("state") as? JsonPrimitive)?.contentOrNull?.let { HhParser.parseSearch(it) }?.vacancies?.firstOrNull()
                ?: app.repo.data.value.list.firstOrNull()?.vacancy
            if (first != null) {
                page(++n, "vacancy", first.url,
                    extraGet = if (opt.accountPages) "/applicant/vacancy_response/popup?vacancyId=${first.id}&isTest=no&lux=true&withoutTest=no" else null)
                if (opt.accountPages) page(++n, "vacancy_response_form", "https://hh.ru/applicant/vacancy_response?vacancyId=${first.id}")
                first.companyId?.let { page(++n, "employer", "https://hh.ru/employer/$it") }
            } else summary.appendLine("Вакансия для снимка не найдена — карточка вакансии пропущена.")
            if (opt.accountPages) {
                page(++n, "my_resumes", "https://hh.ru/applicant/resumes")
                page(++n, "negotiations", "https://hh.ru/applicant/negotiations")
            }
            page(++n, "robots_quiet_page", "https://hh.ru/robots.txt")
            put("app/hh_selectors_effective.json", selectors)
            listOf("hh_apply_direct.js", "hh_apply.js", "hh_snapshot.js").forEach { a -> runCatching { put("app/$a", app.assets.open(a).bufferedReader().use { it.readText() }) } }

            if (opt.scripts) {
                var total = 0L
                val hh = scriptUrls.filter { u -> runCatching { URI(u).host }.getOrNull()?.let { it == "hh.ru" || it.endsWith(".hh.ru") } == true }
                summary.appendLine().appendLine("Скрипты hh.ru: ${hh.size}")
                hh.forEachIndexed { k, u ->
                    if (total > SCRIPTS_MAX) { summary.appendLine("  предел ${SCRIPTS_MAX / 1024 / 1024} МБ — остальные пропущены"); return@forEachIndexed }
                    progress("Снимок: скрипты ${k + 1}/${hh.size}")
                    val bytes = runCatching { download(u) }.onFailure { summary.appendLine("  $u → ошибка: ${it.message}") }.getOrNull() ?: return@forEachIndexed
                    total += bytes.size
                    val name = "scripts/" + URI(u).path.trimStart('/').replace('/', '_').ifBlank { "script_$k.js" }
                    zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
                    summary.appendLine("  $u → ${bytes.size / 1024} КБ")
                }
            }
            put("README.txt", summary.toString())
        }
        FileLog.w("SNAP", "готово: ${out.name}, ${out.length()} байт")
        return out
    }

    private fun download(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 20_000; c.readTimeout = 40_000
            c.setRequestProperty("User-Agent", "HHOtkliki/${BuildConfig.VERSION_NAME} (Android; page snapshot)")
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }
}
