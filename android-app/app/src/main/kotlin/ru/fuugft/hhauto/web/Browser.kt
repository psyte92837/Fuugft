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
class Browser(private val appContext: Context, private val debug: Boolean, private val profileId: () -> String) {
    private val ctx = MutableContextWrapper(appContext)
    private var web: WebView? = null

    private val _url = MutableStateFlow("")
    val url: StateFlow<String> = _url
    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    fun view(): WebView = web ?: WebView(ctx).also { w ->
        w.setupForHh(debug, profileId())
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) { _url.value = u; _loading.value = true; ru.fuugft.hhauto.data.FileLog.w("BROWSER", "открываю $u") }
            override fun onReceivedHttpError(view: WebView, request: android.webkit.WebResourceRequest, r: android.webkit.WebResourceResponse) {
                if (request.url.path?.contains("vacancy_response") == true || request.url.path?.contains("captcha") == true || request.isForMainFrame)
                    ru.fuugft.hhauto.data.FileLog.w("BROWSER", "HTTP ${r.statusCode} ${request.method} ${request.url}")
            }
            override fun onPageFinished(view: WebView, u: String) { _url.value = u; _loading.value = false; ru.fuugft.hhauto.data.WebProfiles.cookies(profileId()).flush() }
            override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) { _url.value = u }
        }
        // Без WebChromeClient сайт не может показывать свои диалоги; ошибки страницы пишем в лог.
        w.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR && !m.message().contains("chrome-extension"))
                    ru.fuugft.hhauto.data.FileLog.w("BROWSER", "консоль: ${m.message().take(300)}")
                return true
            }
        }
        w.loadUrl("https://hh.ru/search/vacancy?text=&area=113")
        web = w
    }

    fun attach(activity: Activity) { ctx.baseContext = activity }
    fun detach() {
        ctx.baseContext = appContext
        web?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }
    }

    /** Смена профиля: браузер создаётся заново с входом нового аккаунта. */
    fun reset() {
        web?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }
        web = null
        _url.value = ""
    }

    fun currentUrl(): String? = web?.url ?: _url.value.ifBlank { null }
    fun load(u: String) = view().loadUrl(u)
    fun canGoBack() = web?.canGoBack() == true
    fun goBack() { web?.goBack() }
}
