package ru.fuugft.hhauto.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Живая проверка на hh.ru: запускается только с HH_LIVE=<папка для отчётов>. */
class ScanLiveTest {
    @Test fun liveDefaultScan() = runBlocking {
        val out = System.getenv("HH_LIVE"); assumeTrue(out != null)
        val specs = Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(Specialization.serializer()),
            File("../app/src/main/assets/professional_roles.json").readText())
        val s = ScanSettings()
        val roles = specs.first { it.id == s.specId }.roles.map { it.id }
        val now = System.currentTimeMillis() / 1000
        val http = HhHttp("HHOtkliki/0.1 (Android; vacancy scanner)")
        val urls = mutableListOf<String>()
        val r = ScanEngine(fetch = { urls += it; http.get(it) }, pause = { delay(2500) }, log = { println("LOG $it") })
            .scan(s, roles, now, matches = { ScanFilter.reject(it, s, emptyList(), now) == null }, progress = { a, b -> println("progress $a $b") })
        val d = ScanEngine.merge(ScanData(settings = s), r, s, "IT", now, 0, false)
        println("requests=${r.requests} scanned=${r.vacancies.size} added=${d.runs.last().added} matched=${d.runs.last().matched} dropped=${d.runs.last().dropped} problem='${r.problem}'")
        println("remote=" + r.vacancies.count { "REMOTE" in it.workFormats } + " maxAgeDays=" + r.vacancies.mapNotNull { it.publishedAt }.minOf { (now - it) / 86400.0 })
        File(out, "scan.html").writeText(ScanReport.html("Вакансии hh.ru: IT", ScanFilter.describe(s), d.items, now))
        File(out, "scan.xlsx").writeBytes(ScanReport.xlsx("Вакансии hh.ru: IT", ScanFilter.describe(s), d.items, now))
        File(out, "scan.csv").writeText(ScanReport.csv(d.items))
        assertTrue(d.items.size in 1..400)
    }
}
