package ru.fuugft.hhauto.web

import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import ru.fuugft.hhauto.core.ApplyOutcome
import ru.fuugft.hhauto.data.FileLog

/**
 * Управляет ВИДИМЫМ WebView сеанса откликов: открывает вакансию и запускает assets/hh_apply.js.
 * Если страница сменилась посреди сценария (переход на отдельную форму отклика), сценарий
 * перезапускается на новой странице с clickedApply=true — повторного нажатия «Откликнуться» нет.
 */
private const val QUIET_URL = "https://hh.ru/robots.txt"

class ApplyController(
    val web: WebView,
    private val script: String,
    private val selectorsJson: String,
) {
    data class Params(
        val auto: Boolean,
        val resumeHash: String?,
        val resumeTitle: String?,
        val letter: String?,
        val letterRequired: Boolean,
        val relocationConfirm: Boolean,
    )

    private var pending: CompletableDeferred<ApplyOutcome>? = null
    private var pageFinished: CompletableDeferred<String>? = null
    private var active: Params? = null
    private var clickedOnce = false
    private var direct = false
    private var waitingFor: String? = null
    /** Итог, пришедший после таймаута. */
    var onLate: ((ApplyOutcome) -> Unit)? = null
    /** Процесс браузера завершён системой — WebView нужно пересоздать. */
    var onGone: (() -> Unit)? = null

    private val client = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                FileLog.w("PAGE", "начало загрузки $url")
            }
            override fun onReceivedError(view: WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) FileLog.w("PAGE", "ошибка загрузки ${request.url}: ${error.errorCode} ${error.description}")
            }
            override fun onReceivedHttpError(view: WebView, request: android.webkit.WebResourceRequest, r: android.webkit.WebResourceResponse) {
                if (request.isForMainFrame) FileLog.w("PAGE", "HTTP ${r.statusCode} ${request.url}")
            }
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                FileLog.w("PAGE", "процесс браузера завершён системой (crash=${detail.didCrash()}) — пересоздаю")
                pending?.let { if (!it.isCompleted) it.complete(ApplyOutcome("UNKNOWN", detail = "браузер перезапущен системой")) }
                onGone?.invoke()
                return true
            }
            override fun onPageFinished(view: WebView, url: String) {
                FileLog.w("PAGE", "загружена $url")
                pageFinished?.let { if (!it.isCompleted) it.complete(url) }
                val p = active
                if (p != null && !direct && pending?.isCompleted == false && clickedOnce) {
                    // Страница сменилась во время сценария — продолжаем на новой странице.
                    if (!url.contains("hh.ru")) {
                        pending?.complete(ApplyOutcome("EXTERNAL", detail = url, url = url))
                    } else {
                        FileLog.w("APPLY", "страница сменилась во время отклика — продолжаю на $url")
                        inject(p, clicked = true)
                    }
                }
            }
    }

    private val chrome = object : android.webkit.WebChromeClient() {
        override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
            if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR)
                FileLog.w("CONSOLE", "${m.message().take(300)} (${m.sourceId().takeLast(60)}:${m.lineNumber()})")
            return true
        }
    }

    init {
        web.addJavascriptInterface(Bridge(), "HhBridge")
    }

    inner class Bridge {
        @JavascriptInterface
        fun log(msg: String) { FileLog.w("JS", msg) }

        @JavascriptInterface
        fun post(json: String) {
            // Завершаем напрямую: View.post у скрытого WebView в фоне может не выполниться
            // (так терялся итог в логе 20.12), а CompletableDeferred потокобезопасен.
            val o = ApplyOutcome.parse(json)
            val p = pending
            if (p != null && !p.isCompleted && (o.vacancyId.isEmpty() || waitingFor == null || o.vacancyId == waitingFor)) p.complete(o)
            else onLate?.invoke(o) // ответ пришёл после таймаута (например, браузер был «заморожен» системой)
        }
    }

    private fun inject(p: Params, clicked: Boolean) {
        val opts = buildJsonObject {
            put("mode", if (p.auto) "auto" else "onetap")
            p.resumeHash?.let { put("resumeHash", it) }
            p.resumeTitle?.let { put("resumeTitle", it) }
            p.letter?.let { put("letter", it) }
            put("letterRequired", p.letterRequired)
            put("relocation", if (p.relocationConfirm) "confirm" else "skip")
            put("clickedApply", clicked)
            put("timeoutMs", 45000)
        }
        // Сценарий ставится один раз на страницу (флаг __hhApplyInstalled), затем запускается.
        web.evaluateJavascript(script + "\n;window.hhApply($selectorsJson, $opts); void 0;", null)
        clickedOnce = true
    }

    /** Открыть вакансию и выполнить сценарий. Возвращает итог (READY в режиме «один тап»). */
    suspend fun run(vacancyUrl: String, p: Params): ApplyOutcome {
        // WebView общий со сбором страниц — каждый раз ставим свой обработчик.
        web.webViewClient = client
        web.webChromeClient = chrome
        active = p
        clickedOnce = false
        val loaded = CompletableDeferred<String>()
        pageFinished = loaded
        web.loadUrl(vacancyUrl)
        val url = withTimeoutOrNull(35_000) { loaded.await() }
            ?: return ApplyOutcome("UNKNOWN", detail = "страница вакансии не загрузилась").also { active = null; FileLog.w("APPLY", "таймаут загрузки $vacancyUrl") }
        pageFinished = null
        delay(800)
        val result = CompletableDeferred<ApplyOutcome>()
        pending = result
        inject(p, clicked = false)
        val o = withTimeoutOrNull(90_000) { result.await() }
            ?: ApplyOutcome("UNKNOWN", detail = "нет ответа сценария за 90 с", url = web.url ?: url).also { FileLog.w("APPLY", "сценарий не ответил за 90 с, страница ${web.url}") }
        active = null
        pending = null
        return o
    }

    /**
     * Отклик запросами самой страницы hh.ru (assets/hh_apply_direct.js), без нажатий.
     * Запросы выполняются на «тихой» странице https://hh.ru/robots.txt: тот же сайт (сессия и _xsrf
     * доступны), но без скриптов hh.ru. Страница вакансии в скрытом браузере сама перезагружалась
     * по кругу и обрывала запросы (лог 20.12, «Failed to fetch»), поэтому её больше не открываем.
     */
    data class CaptchaAnswer(val vacancyId: String, val key: String, val text: String, val state: String)

    /** Получить картинку капчи (CAPTCHA_IMAGE с captchaKey и image). */
    suspend fun captchaImage(directScript: String): ApplyOutcome {
        web.webViewClient = client
        web.webChromeClient = chrome
        direct = true
        if (!ensureQuietPage()) return ApplyOutcome("UNKNOWN", detail = "страница hh.ru не загрузилась")
        val result = CompletableDeferred<ApplyOutcome>()
        pending = result
        web.evaluateJavascript(directScript + "\n;window.hhCaptchaImage(); void 0;", null)
        val o = withTimeoutOrNull(30_000) { result.await() } ?: ApplyOutcome("UNKNOWN", detail = "картинка капчи не загрузилась за 30 с")
        pending = null
        return o
    }

    suspend fun runDirect(vacancyId: String, resumeHash: String, letter: String?, relocationConfirm: Boolean, directScript: String, captcha: CaptchaAnswer? = null): ApplyOutcome {
        web.webViewClient = client
        web.webChromeClient = chrome
        direct = true
        active = null
        var o = attemptDirect(vacancyId, resumeHash, letter, relocationConfirm, directScript, captcha)
        if (o.status == "UNKNOWN" && (o.detail.contains("Failed to fetch") || o.detail.contains("NetworkError") || o.detail.contains("не загрузилась"))) {
            // Сетевой обрыв: повторяем один раз. Повтор начинается с проверки — если отклик
            // всё-таки ушёл, hh.ru ответит alreadyApplied, и второго отклика не будет.
            FileLog.w("APPLY", "сетевая ошибка (${o.detail}) — повтор через 3 с")
            delay(3000)
            quietLoaded = false
            o = attemptDirect(vacancyId, resumeHash, letter, relocationConfirm, directScript, captcha)
        }
        return o
    }

    private var quietLoaded = false

    private suspend fun ensureQuietPage(): Boolean {
        if (quietLoaded && web.url == QUIET_URL) return true
        web.stopLoading()
        val loaded = CompletableDeferred<String>()
        pageFinished = loaded
        web.loadUrl(QUIET_URL)
        // Ждём окончания именно этой страницы (а не перезагрузки предыдущей).
        val ok = withTimeoutOrNull(30_000) {
            var u = loaded.await()
            while (!u.startsWith(QUIET_URL)) {
                val next = CompletableDeferred<String>(); pageFinished = next; u = next.await()
            }
            true
        } ?: false
        pageFinished = null
        quietLoaded = ok
        FileLog.w("APPLY", if (ok) "рабочая страница $QUIET_URL загружена" else "не удалось открыть $QUIET_URL")
        return ok
    }

    private suspend fun attemptDirect(vacancyId: String, resumeHash: String, letter: String?, relocationConfirm: Boolean, directScript: String, captcha: CaptchaAnswer?): ApplyOutcome {
        if (!ensureQuietPage()) return ApplyOutcome("UNKNOWN", detail = "страница hh.ru не загрузилась за 30 с")
        val result = CompletableDeferred<ApplyOutcome>()
        pending = result
        waitingFor = vacancyId
        val opts = buildJsonObject {
            put("vacancyId", vacancyId)
            put("resumeHash", resumeHash)
            letter?.let { put("letter", it) }
            put("relocationConfirm", relocationConfirm)
            if (captcha != null) put("captcha", buildJsonObject { put("key", captcha.key); put("text", captcha.text); put("state", captcha.state) })
        }
        web.evaluateJavascript(directScript + "\n;window.hhApplyDirect($opts); void 0;", null)
        var o = withTimeoutOrNull(40_000) { result.await() }
        if (o == null) {
            // Не идём к следующей вакансии, пока не ясно, ушёл ли этот отклик: ждём тот же ответ ещё до 3 минут.
            FileLog.w("APPLY", "нет ответа hh.ru за 40 с — жду тот же ответ ещё до 3 мин (браузер: ${web.url})")
            web.resumeTimers(); web.onResume()
            o = withTimeoutOrNull(180_000) { result.await() }?.also { FileLog.w("APPLY", "ответ пришёл с задержкой: ${it.status}") }
        }
        o = o ?: ApplyOutcome("UNKNOWN", detail = NO_ANSWER, url = web.url ?: "")
        pending = null
        waitingFor = null
        return o
    }

    companion object { const val NO_ANSWER = "нет ответа hh.ru за 3 мин 40 с" }

    /** Немедленно прервать сценарий на странице (кнопка «Стоп»). */
    fun abort() {
        active = null
        web.evaluateJavascript("window.__hhAbort = true; void 0;", null)
        pending?.let { if (!it.isCompleted) it.complete(ApplyOutcome("CANCELLED")) }
    }

    /** Для «один тап»: ждём, пока пользователь сам нажмёт «Отправить». */
    suspend fun waitUserSubmit(timeoutMs: Long, cancelled: () -> Boolean): ApplyOutcome {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end && !cancelled()) {
            val r = CompletableDeferred<String?>()
            web.evaluateJavascript(script + "\n;window.hhCheck($selectorsJson)") { r.complete(it) }
            val s = decodeJsResult(withTimeoutOrNull(5000) { r.await() })
            if (s != null) {
                val o = ApplyOutcome.parse(s)
                if (o.status != "WAITING") return o
            }
            delay(1500)
        }
        return ApplyOutcome(if (cancelled()) "CANCELLED" else "TIMEOUT")
    }
}
