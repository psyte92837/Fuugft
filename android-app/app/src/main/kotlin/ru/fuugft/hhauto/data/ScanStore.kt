package ru.fuugft.hhauto.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import ru.fuugft.hhauto.core.ScanData
import ru.fuugft.hhauto.core.ScanSettings
import ru.fuugft.hhauto.core.Specialization
import java.io.File

/** Данные сканера (общие для всех аккаунтов: поиск hh.ru публичный). Файл filesDir/scan.json. */
class ScanStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "scan.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _data = MutableStateFlow(load())
    val data: StateFlow<ScanData> = _data

    val specs: List<Specialization> by lazy {
        context.assets.open("professional_roles.json").bufferedReader().use {
            json.decodeFromString(ListSerializer(Specialization.serializer()), it.readText())
        }
    }

    init {
        @OptIn(FlowPreview::class)
        scope.launch { _data.drop(1).debounce(400).collect { save(it) } }
    }

    private fun load(): ScanData = runCatching {
        if (file.exists()) json.decodeFromString(ScanData.serializer(), file.readText()) else ScanData()
    }.getOrElse { FileLog.w("SCAN", "не удалось прочитать scan.json: $it"); ScanData() }

    @Synchronized
    private fun save(d: ScanData) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(ScanData.serializer(), d))
        tmp.renameTo(file)
    }

    /** Сохранить сразу (из фоновой задачи перед завершением процесса). */
    fun flush() = save(_data.value)

    fun update(f: (ScanData) -> ScanData) = _data.update(f)
    fun settings(f: (ScanSettings) -> ScanSettings) = update { it.copy(settings = f(it.settings)) }

    fun spec(id: String): Specialization? = specs.firstOrNull { it.id == id }
}
