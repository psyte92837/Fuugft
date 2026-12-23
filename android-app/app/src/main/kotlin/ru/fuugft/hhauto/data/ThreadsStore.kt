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
import kotlinx.serialization.json.Json
import ru.fuugft.hhauto.core.ThreadsData
import ru.fuugft.hhauto.core.ThreadsSettings
import java.io.File

/** Найденные посты Threads и настройки мониторинга. Файл filesDir/threads.json. */
class ThreadsStore(context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val file = File(context.filesDir, "threads.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _data = MutableStateFlow(load())
    val data: StateFlow<ThreadsData> = _data

    init {
        @OptIn(FlowPreview::class)
        scope.launch { _data.drop(1).debounce(400).collect { save(it) } }
    }

    private fun load(): ThreadsData = runCatching {
        if (file.exists()) json.decodeFromString(ThreadsData.serializer(), file.readText()) else ThreadsData()
    }.getOrElse { FileLog.w("THREADS", "не удалось прочитать threads.json: $it"); ThreadsData() }

    @Synchronized
    private fun save(d: ThreadsData) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(ThreadsData.serializer(), d))
        tmp.renameTo(file)
    }

    fun flush() = save(_data.value)
    fun update(f: (ThreadsData) -> ThreadsData) = _data.update(f)
    fun settings(f: (ThreadsSettings) -> ThreadsSettings) = update { it.copy(settings = f(it.settings)) }
}
