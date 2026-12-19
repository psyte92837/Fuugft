package ru.fuugft.hhauto.web

import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Видимый браузер вкладки «Поиск»: обычный hh.ru, пользователь сам входит и ищет.
 * Один экземпляр на приложение (страница не теряется при переключении вкладок);
 * контекст подменяется на активность, чтобы работали выпадающие списки и диалоги сайта.
 */
class Browser(private val appContext: Context, private val debug: Boolean) {
    private val ctx = MutableContextWrapper(appContext)
    private var web: WebView? = null

    private val _url = MutableStateFlow("")
    val url: StateFlow<String> = _url
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    fun view(): WebView = web ?: WebView(ctx).also { w ->
        w.setupForHh(debug)
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) { _url.value = u; _loading.value = true }
            override fun onPageFinished(view: WebView, u: String) { _url.value = u; _loading.value = false; CookieManager.getInstance().flush() }
            override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) { _url.value = u }
        }
        w.loadUrl("https://hh.ru/search/vacancy?text=&area=113")
        web = w
    }

    fun attach(activity: Activity) { ctx.baseContext = activity }
    fun detach() {
        ctx.baseContext = appContext
        web?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    }

    fun currentUrl(): String? = web?.url ?: _url.value.ifBlank { null }
    fun load(u: String) = view().loadUrl(u)
    fun canGoBack() = web?.canGoBack() == true
    fun goBack() { web?.goBack() }
}
