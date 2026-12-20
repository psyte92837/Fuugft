package ru.fuugft.hhauto

import android.app.Application
import ru.fuugft.hhauto.data.Repo
import ru.fuugft.hhauto.web.Browser
import ru.fuugft.hhauto.web.WebLoader
import ru.fuugft.hhauto.work.Actions
import ru.fuugft.hhauto.work.HhWorkService
import ru.fuugft.hhauto.work.Jobs

class App : Application() {
    lateinit var repo: Repo
        private set
    val loader: WebLoader by lazy { WebLoader(this, BuildConfig.DEBUG) }
    val actions: Actions by lazy { Actions(this) }
    val browser: Browser by lazy { Browser(this, BuildConfig.DEBUG) }
    val jobs: Jobs by lazy { Jobs(this) }
    /** Открыть вакансию с капчей во встроенном браузере (из уведомления). */
    val openCaptcha = kotlinx.coroutines.flow.MutableStateFlow(false)

    override fun onCreate() {
        super.onCreate()
        ru.fuugft.hhauto.data.FileLog.init(this)
        repo = Repo(this)
        ru.fuugft.hhauto.data.FileLog.w("APP", "запуск: " + ru.fuugft.hhauto.data.FileLog.deviceInfo(this))
        HhWorkService.createChannels(this)
        ru.fuugft.hhauto.work.CaptchaNotifier.createChannel(this)
    }
}
