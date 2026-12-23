package ru.fuugft.hhauto.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class LoadResult(val finalUrl: String, val value: String?) {
    val isLogin get() = finalUrl.contains("/account/login") || finalUrl.contains("/account/signup")
    val isCaptcha get() = Regex("/captcha|/checkpoint|/nocaptcha", RegexOption.IGNORE_CASE).containsMatchIn(finalUrl)
}

/** Расшифровка результата evaluateJavascript: строка приходит JSON-кодированной ("\"...\"" или "null"). */
fun decodeJsResult(raw: String?): String? {
    if (raw == null || raw == "null") return null
    return runCatching {
        when (val el = Json.parseToJsonElement(raw)) {
            is JsonNull -> null
            is JsonPrimitive -> el.contentOrNull
            else -> el.toString()
        }
    }.getOrNull()
}

@SuppressLint("SetJavaScriptEnabled")
fun WebView.setupForHh(debug: Boolean, profileId: String) {
    // Профиль аккаунта назначается первым — до любых других вызовов WebView.
    ru.fuugft.hhauto.data.WebProfiles.apply(this, profileId)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.loadsImagesAutomatically = true
    // Обычный User-Agent системного WebView — НЕ подменяем.
    val cm = ru.fuugft.hhauto.data.WebProfiles.cookies(profileId)
    cm.setAcceptCookie(true)
    cm.setAcceptThirdPartyCookies(this, true)
    WebView.setWebContentsDebuggingEnabled(debug)
}

/**
 * Невидимый WebView для чтения страниц hh.ru (выдача, вакансия, список резюме) с cookies пользователя.
 * Работает только на главном потоке; вызывать из корутины.
 */
/**
 * Скрытый WebView для фоновой работы. Когда приложение свёрнуто или экран погашен, окно становится невидимым,
 * и Chromium приостанавливает невидимую страницу: запросы откликов «висят», пока приложение не откроют
 * (лог 23.12 17:04–17:08: пять ответов hh.ru пришли разом в момент открытия приложения).
 * Наш скрытый WebView и так никогда не виден пользователю — сообщаем ему, что окно видимо, чтобы работа шла и в фоне.
 */
class KeepAliveWebView(context: Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(android.view.View.VISIBLE)
        if (visibility != android.view.View.VISIBLE) { resumeTimers(); onResume() }
    }
}

class WebLoader(private val context: Context, private val debug: Boolean, private val profileId: () -> String) {
    private var web: WebView? = null
    private var prevUrl: String? = null
    private var activity: java.lang.ref.WeakReference<android.app.Activity>? = null

    private fun ensure(): WebView = web ?: KeepAliveWebView(context.applicationContext).also {
        it.setupForHh(debug, profileId())
        it.settings.loadsImagesAutomatically = false
        // Скрытый браузер не виден, и по умолчанию система понижает приоритет его процесса —
        // в фоне его «замораживают», и запросы откликов встают (лог 21.12 12:42). Держим приоритет.
        if (android.os.Build.VERSION.SDK_INT >= 26) it.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        it.layout(0, 0, 1080, 2200)
        web = it
    }

    /**
     * Скрытый WebView держим прикреплённым к окну активности (прозрачный, под интерфейсом): у полностью
     * откреплённого WebView некоторые версии Android приостанавливают таймеры и рендер страницы.
     */
    fun attach(activity: android.app.Activity) {
        this.activity = java.lang.ref.WeakReference(activity)
        val w = ensure()
        (w.parent as? android.view.ViewGroup)?.removeView(w)
        val rootView = activity.findViewById<android.view.ViewGroup>(android.R.id.content) ?: return
        w.alpha = 0f
        // Скрытая страница не должна получать касания пользователя.
        w.setOnTouchListener { _, _ -> true }
        w.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // Полный размер окна (страница вёрстается как на телефоне), но под интерфейсом и прозрачный.
        rootView.addView(w, 0, android.view.ViewGroup.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun detach() {
        web?.let {
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.layout(0, 0, 1080, 2200)
        }
    }

    /** Скрытый WebView — для фоновых откликов. */
    fun webView(): WebView = ensure().also { it.resumeTimers(); it.onResume() }

    /**
     * Загрузить страницу и выполнить js. Если waitMs > 0 — повторять js, пока он не вернёт
     * непустой результат (для страниц, которые дорисовываются скриптами после загрузки).
     */
    suspend fun load(url: String, js: String, timeoutMs: Long = 35_000, waitMs: Long = 0): LoadResult = withContext(Dispatchers.Main) {
        val w = ensure()
        val finished = CompletableDeferred<String>()
        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {}
            override fun onPageFinished(view: WebView, u: String) {
                // Учитываем только запрошенную страницу: предыдущая могла ещё перезагружаться.
                // Редирект на другую страницу (например, /applicant/resumes → /applicant/profile/me) — тоже наш.
                if (!finished.isCompleted && (samePage(u, url) || prevUrl == null || !samePage(u, prevUrl!!))) finished.complete(u)
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                ru.fuugft.hhauto.data.FileLog.w("LOAD", "процесс браузера завершён системой — пересоздаю")
                view.post { reset() }
                return true
            }
        }
        ru.fuugft.hhauto.data.FileLog.w("LOAD", "открываю $url")
        prevUrl = w.url
        w.stopLoading()
        // Метка на старой странице: событие «загружено» может прийти от прерванной старой загрузки
        // уже с новым адресом (лог 21.12 14:33 — прочитан профиль вместо выдачи). Читаем, только когда метки нет.
        val marked = CompletableDeferred<Unit>()
        w.evaluateJavascript("window.__hhOldPage=true;1") { marked.complete(Unit) }
        withTimeoutOrNull(2_000) { marked.await() }
        w.loadUrl(url)
        val deadline = System.currentTimeMillis() + timeoutMs
        val finalUrl = withTimeoutOrNull(timeoutMs) { finished.await() } ?: return@withContext LoadResult(w.url ?: url, null)
        while (true) {
            val st = CompletableDeferred<String?>()
            w.evaluateJavascript("(function(){return window.__hhOldPage?'old':document.readyState})()") { st.complete(it) }
            val v = decodeJsResult(withTimeoutOrNull(5_000) { st.await() })
            if (v != null && v != "old" && v != "loading") break
            if (System.currentTimeMillis() > deadline) {
                ru.fuugft.hhauto.data.FileLog.w("LOAD", "новая страница не открылась вовремя: $url (состояние $v)")
                return@withContext LoadResult(w.url ?: url, null)
            }
            delay(300)
        }
        // Состояние рендерится сервером, но дадим странице мгновение на гидрацию.
        delay(400)
        val end = System.currentTimeMillis() + waitMs
        var value: String?
        while (true) {
            val res = CompletableDeferred<String?>()
            w.evaluateJavascript(js) { res.complete(it) }
            value = decodeJsResult(withTimeoutOrNull(10_000) { res.await() })
            val empty = value.isNullOrBlank() || value == "[]" || value.length < 3
            if (!empty || System.currentTimeMillis() >= end) break
            delay(700)
        }
        ru.fuugft.hhauto.data.FileLog.w("LOAD", "загружено ${w.url ?: finalUrl}; результат ${value?.length ?: 0} симв.")
        LoadResult(w.url ?: finalUrl, value)
    }

    /** Выполнить JS на текущей странице скрытого браузера; результат — строка (JSON-строки раскодируются). */
    suspend fun eval(js: String, timeoutMs: Long = 10_000): String? = withContext(Dispatchers.Main) {
        val d = CompletableDeferred<String?>()
        ensure().evaluateJavascript(js) { d.complete(it) }
        decodeJsResult(withTimeoutOrNull(timeoutMs) { d.await() })
    }

    private fun samePage(a: String, b: String): Boolean {
        val x = android.net.Uri.parse(a); val y = android.net.Uri.parse(b)
        val hx = (x.host ?: "").removePrefix("m."); val hy = (y.host ?: "").removePrefix("m.")
        // Редирект на вход/капчу тоже считаем «своей» загрузкой — это обрабатывают вызывающие.
        return (hx == hy && (x.path ?: "") == (y.path ?: "")) || (x.path ?: "").startsWith("/account/") || (x.path ?: "").contains("captcha")
    }

    /** Смена профиля: старый WebView уничтожается, новый создаётся с профилем нового аккаунта. */
    fun reset() {
        web?.let { (it.parent as? android.view.ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }
        web = null
        activity?.get()?.let { attach(it) }
    }

    fun destroy() {
        web?.destroy()
        web = null
    }

    companion object {
        /** Список резюме со страницы /applicant/resumes: [{h: hash, t: title}]. */
        /**
         * Список резюме: [{h: hash, t: title}]. hh.ru перенёс «Мои резюме» на /applicant/profile/me,
         * поэтому берём и ссылки /resume/<hash>, и объекты с hash+title из встроенного состояния страницы.
         */
        const val RESUMES_JS = """(function(){var m={};function add(h,t){if(!h||!/^[0-9a-f]{20,}$/.test(h))return;t=(t||'').trim().split('\n')[0];if(!(h in m)||(t&&(!m[h]||t.length>m[h].length)&&t.length<120))m[h]=t;}
document.querySelectorAll('a[href*="/resume/"]').forEach(function(a){var x=(a.getAttribute('href')||'').match(/\/resume\/([0-9a-f]{20,})/);if(x)add(x[1],a.innerText);});
try{var el=document.getElementById('HH-Lux-InitialState');if(el){var st=JSON.parse(el.textContent||el.innerHTML);var seen=0;(function walk(o,d){if(!o||typeof o!=='object'||d>14||seen>200000)return;seen++;if(Array.isArray(o)){for(var i=0;i<o.length;i++)walk(o[i],d+1);return;}
var h=o.hash||(o._attributes&&o._attributes.hash);var t=o.title;if(t&&typeof t==='object')t=t.value||(Array.isArray(t)&&t[0]&&(t[0].string||t[0].value));if(typeof h==='string'&&typeof t==='string')add(h,t);
for(var k in o)if(Object.prototype.hasOwnProperty.call(o,k))walk(o[k],d+1);})(st,0);}}catch(e){}
return JSON.stringify(Object.keys(m).map(function(h){return {h:h,t:m[h]};}));})()"""

        /** Текст резюме со страницы /resume/<hash>. */
        const val RESUME_TEXT_JS = """(function(){var r=document.querySelector('[data-qa="resume-block-title-position"]');var el=document.querySelector('main')||document.querySelector('.resume-applicant')||document.body;return (el.innerText||'').replace(/\n{3,}/g,'\n\n').slice(0,12000);})()"""
    }
}
