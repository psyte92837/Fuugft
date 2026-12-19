package ru.fuugft.hhauto.data

import android.content.Context
import android.os.Build
import android.webkit.WebView
import ru.fuugft.hhauto.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Подробный лог в файл (filesDir/logs/hh_log.txt, ротация по 3 МБ).
 * Выгружается кнопкой «Выгрузить логи» в Журнале — чтобы прислать разработчику.
 */
object FileLog {
    private var dir: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private const val MAX = 3L * 1024 * 1024

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "logs").apply { mkdirs() }
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            w("CRASH", "${t.name}: ${android.util.Log.getStackTraceString(e)}")
            prev?.uncaughtException(t, e)
        }
    }

    private fun current(): File? = dir?.let { File(it, "hh_log.txt") }

    @Synchronized
    fun w(tag: String, msg: String) {
        android.util.Log.d("HhAuto/$tag", msg.take(3000))
        val f = current() ?: return
        runCatching {
            if (f.length() > MAX) f.renameTo(File(f.parentFile, "hh_log.1.txt"))
            f.appendText("${fmt.format(Date())} [$tag] $msg\n")
        }
    }

    fun deviceInfo(ctx: Context): String {
        val wv = runCatching { WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } }.getOrNull()
        return "Приложение ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})${if (BuildConfig.DEBUG) " debug" else ""}; " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}); ${Build.MANUFACTURER} ${Build.MODEL}; WebView: ${wv ?: "?"}; " +
            "${ctx.resources.displayMetrics.widthPixels}x${ctx.resources.displayMetrics.heightPixels}"
    }

    /** Файл для отправки: заголовок с устройством + предыдущий и текущий лог. */
    @Synchronized
    fun export(ctx: Context): File {
        val out = File(ctx.cacheDir, "hh_log_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())}.txt")
        out.bufferedWriter().use { w ->
            w.write("HH Отклики — лог\n${deviceInfo(ctx)}\nВыгружено: ${fmt.format(Date())}\n\n")
            listOfNotNull(dir?.let { File(it, "hh_log.1.txt") }, current()).filter { it.exists() }.forEach { w.write(it.readText()) }
        }
        ctx.cacheDir.listFiles { f -> f.name.startsWith("hh_log_") && f != out }?.forEach { it.delete() }
        return out
    }

    fun clear() {
        dir?.listFiles()?.forEach { it.delete() }
    }
}
