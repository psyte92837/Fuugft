package ru.fuugft.hhauto.work

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.R
import ru.fuugft.hhauto.data.CaptchaPause
import ru.fuugft.hhauto.data.FileLog
import ru.fuugft.hhauto.ui.MainActivity

/**
 * Капча — человек в цикле: отклики приостанавливаются, пользователь получает уведомление,
 * сам проходит проверку hh.ru в приложении и продолжает одним нажатием.
 * Напоминание через N минут только напоминает — само ничего не отправляет.
 */
object CaptchaNotifier {
    const val CHANNEL = "captcha"
    const val EXTRA_CAPTCHA = "ru.fuugft.hhauto.CAPTCHA"
    private const val ID = 1003

    fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        ctx.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Нужна проверка hh.ru", NotificationManager.IMPORTANCE_HIGH))
    }

    fun show(ctx: Context, p: CaptchaPause, reminder: Boolean) {
        val text = (if (reminder) "Отклики всё ещё на паузе. " else "Отклики приостановлены. ") +
            "Откройте приложение, пройдите проверку на вакансии «${p.title}» и нажмите «Продолжить»."
        val open = PendingIntent.getActivity(
            ctx, 3, Intent(ctx, MainActivity::class.java).putExtra(EXTRA_CAPTCHA, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("hh.ru просит подтвердить, что вы не робот")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(open)
            .setAutoCancel(true)
            .apply {
                // В напоминании — кнопка «Продолжить»: решение продолжать принимает человек нажатием.
                // Если hh.ru всё ещё требует проверку, первый же отклик снова поставит паузу.
                if (reminder) addAction(0, "Продолжить", PendingIntent.getForegroundService(
                    ctx, 5, Intent(ctx, HhWorkService::class.java).setAction(HhWorkService.ACTION_RESUME),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(ID, n) }
    }

    fun cancel(ctx: Context) {
        runCatching { NotificationManagerCompat.from(ctx).cancel(ID) }
        cancelReminder(ctx)
    }

    private fun reminderIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 4, Intent(ctx, CaptchaReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun scheduleReminder(ctx: Context, minutes: Int) {
        if (minutes <= 0) return
        val am = ctx.getSystemService(AlarmManager::class.java)
        // Неточный будильник: разрешение на точные не нужно, погрешность в пару минут не важна.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + minutes * 60_000L, reminderIntent(ctx))
        FileLog.w("CAPTCHA", "напоминание через $minutes мин")
    }

    private fun cancelReminder(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(reminderIntent(ctx))
    }
}

class CaptchaReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        val p = app.repo.data.value.captcha ?: return
        FileLog.w("CAPTCHA", "напоминание: отклики всё ещё на паузе")
        CaptchaNotifier.show(context, p, reminder = true)
    }
}
