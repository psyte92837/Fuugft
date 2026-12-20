package ru.fuugft.hhauto.work

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.R
import ru.fuugft.hhauto.ui.MainActivity

/** Foreground-служба: держит процесс живым и показывает плашку с прогрессом фоновой задачи. */
class HhWorkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        if (intent?.action == ACTION_STOP) {
            app.jobs.cancel()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESUME && !app.jobs.isRunning()) {
            ru.fuugft.hhauto.data.FileLog.w("CAPTCHA", "пользователь нажал «Продолжить» в уведомлении")
            app.actions.applyChecked()
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, PROGRESS_ID, progress(app.jobs.busy.value ?: "Запуск…"), type)
        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "hhauto:work").apply { acquire(3 * 60 * 60 * 1000L) }
        }
        if (watcher == null) {
            watcher = scope.launch {
                var started = false
                app.jobs.busy.collect { text ->
                    if (text != null) {
                        started = true
                        notify(PROGRESS_ID, progress(text))
                    } else if (started || !app.jobs.isRunning()) {
                        finish(app.jobs.lastResult ?: "Готово")
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun finish(result: String) {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notify(DONE_ID, NotificationCompat.Builder(this, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("HH Отклики")
            .setContentText(result)
            .setStyle(NotificationCompat.BigTextStyle().bigText(result))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build())
        stopSelf()
    }

    private fun progress(text: String): Notification = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(R.drawable.ic_stat)
        .setContentTitle("HH Отклики — работает в фоне")
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(0, 0, true)
        .setContentIntent(openApp())
        .addAction(0, "Остановить", PendingIntent.getService(
            this, 1, Intent(this, HhWorkService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .build()

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun notify(id: Int, n: Notification) {
        runCatching { NotificationManagerCompat.from(this).notify(id, n) }
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_PROGRESS = "progress"
        const val CHANNEL_DONE = "done"
        private const val PROGRESS_ID = 1001
        private const val DONE_ID = 1002
        private const val ACTION_STOP = "ru.fuugft.hhauto.STOP"
        const val ACTION_RESUME = "ru.fuugft.hhauto.RESUME"

        fun createChannels(ctx: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, "Работа в фоне", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, "Результаты", NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, HhWorkService::class.java))
        }
    }
}
