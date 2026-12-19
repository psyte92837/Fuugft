package ru.fuugft.hhauto

import android.app.Application
import ru.fuugft.hhauto.data.Pipeline
import ru.fuugft.hhauto.data.Repo
import ru.fuugft.hhauto.web.WebLoader
import ru.fuugft.hhauto.work.HhWorkService
import ru.fuugft.hhauto.work.Jobs

class App : Application() {
    lateinit var repo: Repo
        private set
    val loader: WebLoader by lazy { WebLoader(this, BuildConfig.DEBUG) }
    val pipeline: Pipeline by lazy { Pipeline(repo, loader) }
    val jobs: Jobs by lazy { Jobs(this) }

    override fun onCreate() {
        super.onCreate()
        repo = Repo(this)
        HhWorkService.createChannels(this)
    }
}
