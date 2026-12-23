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
    lateinit var profiles: ru.fuugft.hhauto.data.ProfilesStore
        private set
    val loader: WebLoader by lazy { WebLoader(this, BuildConfig.DEBUG) { profiles.activeId } }
    /** Отдельный скрытый браузер сканера: не мешает откликам, которые идут в loader. Тот же вход (профиль WebView). */
    val scanLoader: WebLoader by lazy { WebLoader(this, BuildConfig.DEBUG) { profiles.activeId } }
    /** Скрытый браузер мониторинга Threads (тот же профиль WebView — вход в Threads общий с вкладкой «Поиск»). */
    val threadsLoader: WebLoader by lazy { WebLoader(this, BuildConfig.DEBUG) { profiles.activeId } }
    val threads: ru.fuugft.hhauto.data.ThreadsStore by lazy { ru.fuugft.hhauto.data.ThreadsStore(this) }
    val actions: Actions by lazy { Actions(this) }
    val browser: Browser by lazy { Browser(this, BuildConfig.DEBUG) { profiles.activeId } }
    val jobs: Jobs by lazy { Jobs(this) }
    /** Сканер вакансий: данные общие для всех аккаунтов. */
    val scan: ru.fuugft.hhauto.data.ScanStore by lazy { ru.fuugft.hhauto.data.ScanStore(this) }
    /** Открыть вакансию с капчей во встроенном браузере (из уведомления). */
    val openCaptcha = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Открыть вкладку по имени Tab (из уведомления). */
    val openTab = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Открыть адрес во встроенном браузере вкладки «Поиск» (из уведомления). */
    val openUrl = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** Последний снимок страниц hh.ru (ZIP в cacheDir). */
    val snapshotFile = kotlinx.coroutines.flow.MutableStateFlow<java.io.File?>(null)

    /** Переключить аккаунт: данные, вход (профиль WebView) и оба браузера. Только когда ничего не выполняется. */
    fun switchProfile(id: String): Boolean {
        if (jobs.isRunning()) { jobs.toast("Дождитесь окончания или остановите текущую задачу."); return false }
        if (id == profiles.activeId) return true
        val name = profiles.state.value.list.firstOrNull { it.id == id }?.name ?: return false
        ru.fuugft.hhauto.data.FileLog.w("PROFILE", "переключение на «$name» ($id)")
        ru.fuugft.hhauto.work.CaptchaNotifier.cancel(this)
        repo.switchTo(id)
        profiles.activate(id)
        actions.resetForProfile()
        loader.reset()
        scanLoader.reset()
        threadsLoader.reset()
        browser.reset()
        return true
    }

    fun deleteProfile(id: String) {
        if (id == ru.fuugft.hhauto.data.MAIN || id == profiles.activeId) return
        ru.fuugft.hhauto.data.FileLog.w("PROFILE", "удаление профиля $id")
        profiles.remove(id)
        repo.deleteData(id)
        ru.fuugft.hhauto.data.WebProfiles.delete(id)
    }

    override fun onCreate() {
        super.onCreate()
        ru.fuugft.hhauto.data.FileLog.init(this)
        profiles = ru.fuugft.hhauto.data.ProfilesStore(this)
        repo = Repo(this, profiles.activeId)
        ru.fuugft.hhauto.data.FileLog.w("APP", "запуск: " + ru.fuugft.hhauto.data.FileLog.deviceInfo(this))
        HhWorkService.createChannels(this)
        ru.fuugft.hhauto.work.CaptchaNotifier.createChannel(this)
        ru.fuugft.hhauto.work.Scanner.createChannel(this)
        ru.fuugft.hhauto.work.ThreadsMonitor.createChannel(this)
    }
}
