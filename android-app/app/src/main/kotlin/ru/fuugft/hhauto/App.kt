package ru.fuugft.hhauto

import android.app.Application
import ru.fuugft.hhauto.data.Pipeline
import ru.fuugft.hhauto.data.Repo
import ru.fuugft.hhauto.web.WebLoader

class App : Application() {
    lateinit var repo: Repo
        private set
    val loader: WebLoader by lazy { WebLoader(this, BuildConfig.DEBUG) }
    val pipeline: Pipeline by lazy { Pipeline(repo, loader) }

    override fun onCreate() {
        super.onCreate()
        repo = Repo(this)
    }
}
