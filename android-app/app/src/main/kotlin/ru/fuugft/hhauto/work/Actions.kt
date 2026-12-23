package ru.fuugft.hhauto.work

import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ru.fuugft.hhauto.App
import ru.fuugft.hhauto.core.Application
import ru.fuugft.hhauto.core.ApplyStatus
import ru.fuugft.hhauto.core.HhParser
import ru.fuugft.hhauto.core.Resume
import ru.fuugft.hhauto.core.SearchCollect
import ru.fuugft.hhauto.core.TitleFilter
import ru.fuugft.hhauto.core.Vacancy
import ru.fuugft.hhauto.core.ru
import ru.fuugft.hhauto.data.FileLog
import ru.fuugft.hhauto.data.CaptchaPause
import ru.fuugft.hhauto.data.Item
import ru.fuugft.hhauto.data.StopException
import ru.fuugft.hhauto.web.ApplyController
import ru.fuugft.hhauto.web.WebLoader
import kotlin.random.Random

/** Сбор найденных вакансий, загрузка резюме и фоновые отклики. */
class Actions(private val app: App) {
    private val repo get() = app.repo
    private val loader get() = app.loader
    private fun now() = System.currentTimeMillis() / 1000

    /** Вакансии, которые будут пропущены без попытки отклика. */
    fun willSkip(v: Vacancy, letterEnabled: Boolean): ApplyStatus? = when {
        v.userTestPresent -> ApplyStatus.SKIPPED_TEST
        v.letterRequired && !letterEnabled -> ApplyStatus.SKIPPED_LETTER
        else -> null
    }

    fun collect(searchUrl: String?) = app.jobs.launch("Сбор вакансий") { progress ->
        if (!SearchCollect.isSearchUrl(searchUrl)) throw StopException("Сначала выполните поиск на hh.ru: введите запрос и откройте список вакансий, затем нажмите «Собрать».")
        val s = repo.data.value.settings
        val keep: (Vacancy) -> Boolean = { TitleFilter.matches(it.name, s.titleInclude, s.titleExclude) }
        val all = mutableListOf<Vacancy>()
        var page = 0
        while (page < 20) {
            progress("Сбор: страница ${page + 1}, найдено ${SearchCollect.filter(all, now(), s.days, s.maxCount, keep).size}")
            val r = loader.load(SearchCollect.pageUrl(searchUrl!!, page), HhParser.EXTRACT_STATE_JS)
            if (r.isCaptcha) throw StopException("hh.ru просит подтвердить, что вы не робот. Пройдите проверку во вкладке «Поиск» и повторите.")
            val parsed = r.value?.let { HhParser.parseSearch(it, now()) }
                ?: throw StopException("Не удалось прочитать выдачу hh.ru (${r.finalUrl}).").also { FileLog.w("COLLECT", "нет данных выдачи на ${r.finalUrl}") }
            FileLog.w("COLLECT", "страница ${page + 1}: ${r.finalUrl}; вакансий ${parsed.vacancies.size}; всего по поиску ${parsed.total}")
            all += parsed.vacancies
            if (!SearchCollect.needMore(parsed.vacancies, SearchCollect.filter(all, now(), s.days, s.maxCount, keep).size, now(), s.days, s.maxCount)) break
            page++
            delay(Random.nextLong(1500, 3000))
        }
        val list = SearchCollect.filter(all, now(), s.days, s.maxCount, keep)
        repo.update { d ->
            d.copy(list = list.map { v -> Item(v, checked = willSkip(v, s.letterEnabled) == null) }, listSearchUrl = searchUrl)
        }
        repo.log("Собрано ${list.size} вакансий: $searchUrl")
        val skip = list.count { willSkip(it, s.letterEnabled) != null }
        val dropped = SearchCollect.filter(all, now(), s.days, Int.MAX_VALUE).count { !keep(it) }
        if (dropped > 0) FileLog.w("COLLECT", "отсеяно по названию: $dropped")
        "Найдено ${list.size} вакансий за ${s.days} дн." + (if (dropped > 0) " Отсеяно по названию: $dropped." else "") + if (skip > 0) " $skip из них будут пропущены (тест или нужно письмо) — они не отмечены." else ""
    }

    /** Убрать из текущего списка вакансии, не подходящие под фильтр названия (обработанные не трогаем). */
    fun applyTitleFilter(): Int {
        val s = repo.data.value.settings
        var removed = 0
        repo.update { d ->
            val kept = d.list.filter { it.status != null || TitleFilter.matches(it.vacancy.name, s.titleInclude, s.titleExclude) }
            removed = d.list.size - kept.size
            d.copy(list = kept)
        }
        repo.log("Фильтр по названию: убрано $removed")
        return removed
    }

    fun loadResumes() = app.jobs.launch("Загрузка резюме", background = false) { progress ->
        progress("Открываю «Мои резюме» на hh.ru…")
        val r = loader.load("https://hh.ru/applicant/resumes", WebLoader.RESUMES_JS, waitMs = 12_000)
        if (r.isLogin) throw StopException("Нет входа в hh.ru. Войдите во вкладке «Поиск» (кнопка «Войти» на сайте) и повторите.")
        val arr = r.value?.let { runCatching { Json.parseToJsonElement(it) as? JsonArray }.getOrNull() }
        val list = arr.orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val h = (o["h"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            Resume(h, (o["t"] as? JsonPrimitive)?.content?.ifBlank { null } ?: "Резюме")
        }
        repo.log("Мои резюме: ${r.finalUrl} — найдено ${list.size}")
        if (list.isEmpty()) throw StopException("На странице «Мои резюме» резюме не найдены (${r.finalUrl}). Проверьте вход на hh.ru.")
        repo.settings { st ->
            st.copy(resumes = list, resumeHash = st.resumeHash?.takeIf { h -> list.any { it.hash == h } } ?: list.singleOrNull()?.hash)
        }
        "Найдено резюме: ${list.size}" + if (list.size > 1) ". Отметьте нужное галочкой." else ""
    }

    private var ctl: ApplyController? = null
    /** Контроллер привязан к скрытому WebView текущего профиля; при смене профиля создаётся заново. */
    private val controller: ApplyController
        get() {
            val w = loader.webView()
            return ctl?.takeIf { it.web === w } ?: ApplyController(w, repo.applyScript(), repo.selectorsJson()).also { c ->
                ctl = c
                c.onGone = { loader.reset() }
                c.onLate = { o -> lateResult(o) }
            }
        }

    /** Итог, пришедший после таймаута: если отклик на самом деле ушёл — исправляем статус в списке и журнале. */
    private fun lateResult(o: ru.fuugft.hhauto.core.ApplyOutcome) {
        FileLog.w("APPLY", "поздний ответ: ${o.status} по вакансии ${o.vacancyId} ${o.detail}")
        if (o.status != "SENT" && o.status != "ALREADY_APPLIED") return
        val d = repo.data.value
        val item = d.list.firstOrNull { it.vacancy.id == o.vacancyId } ?: return
        val resume = d.settings.resume?.hash ?: ""
        val st = if (o.status == "SENT") ApplyStatus.SENT else ApplyStatus.ALREADY_APPLIED
        repo.record(Application(item.vacancy.id, item.vacancy.name, item.vacancy.company, resume, st, "ответ hh.ru пришёл с опозданием", false, now()))
        repo.log("Отклик на «${item.vacancy.name}» всё-таки ушёл (ответ пришёл с опозданием)")
    }

    fun resetForProfile() { ctl = null; captchaImage.value = null }
    private val directScript by lazy { app.assets.open("hh_apply_direct.js").bufferedReader().use { it.readText() } }

    /** Картинка капчи для окна в приложении: ключ и data:URL; null — нет/загружается. */
    val captchaImage = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)

    /** Запросить у hh.ru новую картинку капчи (проверку проходит пользователь в окне приложения). */
    fun loadCaptchaImage() = app.jobs.launch("Капча: загрузка картинки", background = false) {
        captchaImage.value = null
        val o = controller.captchaImage(directScript)
        if (o.status != "CAPTCHA_IMAGE" || o.image.isBlank()) throw StopException("Не удалось загрузить картинку капчи: ${o.detail}. Попробуйте ещё раз или пройдите проверку на вакансии во вкладке «Поиск».")
        captchaImage.value = o.captchaKey to o.image
        null
    }

    /** Пользователь ввёл текст с картинки: отправляем отклик на вакансию с капчей и продолжаем блок. */
    fun submitCaptcha(text: String) {
        val p = repo.data.value.captcha ?: return
        val key = captchaImage.value?.first ?: return
        captchaImage.value = null
        FileLog.w("CAPTCHA", "пользователь ввёл ответ на капчу (${text.length} симв.)")
        applyChecked(ApplyController.CaptchaAnswer(p.vacancyId, key, text.trim(), p.state))
    }

    fun applyChecked(answer: ApplyController.CaptchaAnswer? = null) = app.jobs.launch("Отклики") { progress ->
        val d = repo.data.value
        val s = d.settings
        val resume = s.resume ?: throw StopException("Выберите резюме в «Настройках».")
        val letter = s.letterText.trim().takeIf { s.letterEnabled && it.isNotEmpty() }
        if (s.letterEnabled && letter == null) throw StopException("Включено сопроводительное письмо, но текст пустой. Заполните его в «Настройках».")
        // Новый запуск (в т.ч. «Продолжить» после капчи) снимает паузу и напоминание.
        if (d.captcha != null) { repo.update { it.copy(captcha = null) }; CaptchaNotifier.cancel(app) }
        val allPending = d.list.filter { it.checked && it.status == null }
        if (allPending.isEmpty()) throw StopException("Нет отмеченных вакансий.")
        // Блоками: за одно нажатие — не больше batchSize, следующий блок — по следующему нажатию.
        val items = allPending.take(s.batchSize.coerceIn(1, 500))
        val leftAfter = allPending.size - items.size
        FileLog.w("APPLY", "=== старт откликов: ${items.size} вакансий; резюме «${resume.title}» (${resume.hash.take(6)}…); письмо: ${if (letter != null) "да, ${letter.length} симв." else "нет"}; " +
            "пауза ${s.pauseMinSec}-${s.pauseMaxSec} с; ${FileLog.deviceInfo(app)}")
        var sent = 0
        var skipped = 0
        var failsInRow = 0
        val gentle = s.gentleAfterCaptcha && d.gentleUntil > System.currentTimeMillis()
        if (gentle) FileLog.w("APPLY", "щадящий режим после капчи: паузы ×2, перерыв каждые 5–7 откликов")
        val pauseK = if (gentle) 2 else 1
        // Длинный перерыв после каждых N запросов к hh.ru (N и длительность — случайно в диапазонах из настроек).
        fun nextBreakAt() = when {
            gentle -> Random.nextInt(5, 8)
            s.breakEveryMin <= 0 -> Int.MAX_VALUE
            else -> Random.nextInt(s.breakEveryMin, maxOf(s.breakEveryMin, s.breakEveryMax) + 1)
        }
        var requests = 0
        var breakAt = nextBreakAt()
        try {
        for ((i, item) in items.withIndex()) {
            val v = item.vacancy
            progress("Отклик ${i + 1}/${items.size}: ${v.name}\nОтправлено $sent · пропущено $skipped")
            val pre = willSkip(v, letter != null)
            FileLog.w("APPLY", "--- ${i + 1}/${items.size} ${v.url} «${v.name}» / ${v.company}; тест=${v.userTestPresent}, письмо обязательно=${v.letterRequired}" + (pre?.let { " → пропуск без открытия: $it" } ?: ""))
            var outcome: ru.fuugft.hhauto.core.ApplyOutcome? = null
            val (status, detail) = if (pre != null) {
                pre to null
            } else {
                val o = controller.runDirect(v.id, resume.hash, letter, s.relocationConfirm, directScript,
                    captcha = answer?.takeIf { it.vacancyId == v.id })
                outcome = o
                FileLog.w("APPLY", "результат ${o.status} (HTTP ${o.http}): ${o.detail}")
                if (o.status == "UNKNOWN" && o.detail == ru.fuugft.hhauto.web.ApplyController.NO_ANSWER)
                    // Не ошибка вакансии: молчит hh.ru или сеть. Вакансию не отмечаем обработанной (если ответ придёт позже — статус исправится сам).
                    throw StopException("hh.ru не отвечает почти 4 минуты (сеть или телефон приостановил приложение) — остановлено, чтобы не копить ошибки. Необработанные вакансии остались отмеченными, нажмите «Откликнуться», чтобы продолжить. Отправлено: $sent.")
                if (o.status == "LIMIT") throw StopException("hh.ru: исчерпан дневной лимит откликов. Продолжите завтра — необработанные вакансии останутся отмеченными. Отправлено: $sent.")
                if (o.snapshot.isNotBlank()) FileLog.w("SNAPSHOT", o.snapshot)
                o.toStatus() to listOf(o.detail, if (o.dataQa.isNotEmpty()) "data-qa: " + o.dataQa.take(20).joinToString() else "")
                    .filter { it.isNotBlank() }.joinToString("; ").ifBlank { null }
            }
            if (status == ApplyStatus.CAPTCHA) {
                // Человек в цикле: вакансию не отмечаем обработанной, ставим паузу и зовём пользователя.
                val pause = CaptchaPause(v.id, v.url, v.name, now(), state = outcome?.captchaState.orEmpty(),
                    kind = outcome?.captchaKind?.ifBlank { "hh" } ?: "hh", wrong = answer?.vacancyId == v.id)
                val endOfDay = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 23); set(java.util.Calendar.MINUTE, 59); set(java.util.Calendar.SECOND, 59)
                }.timeInMillis
                repo.update { it.copy(captcha = pause, gentleUntil = if (s.gentleAfterCaptcha) endOfDay else it.gentleUntil) }
                FileLog.w("CAPTCHA", "капча на ${v.url} — отклики приостановлены, ждём пользователя")
                CaptchaNotifier.show(app, pause, reminder = false)
                CaptchaNotifier.scheduleReminder(app, s.captchaReminderMin)
                app.openCaptcha.value = true // если приложение открыто — сразу показать окно капчи
                throw StopException(if (pause.wrong) "Текст с картинки не подошёл — введите новый." else "Отклики на паузе: hh.ru просит подтвердить, что вы не робот. Введите текст с картинки в окне приложения — блок продолжится сам. Отправлено в этом блоке: $sent.", quiet = true)
            }
            if (status == ApplyStatus.CANCELLED) break
            if (status == ApplyStatus.LOGIN) throw StopException("hh.ru просит войти в аккаунт. Войдите во вкладке «Поиск» и запустите снова. Отправлено: $sent.")
            repo.record(Application(v.id, v.name, v.company, resume.hash, status, detail, letter != null && status == ApplyStatus.SENT, now()))
            if (status == ApplyStatus.SENT) sent++ else skipped++
            if (status == ApplyStatus.FAILED) {
                failsInRow++
                repo.log("Ошибка на «${v.name}»: $detail")
                if (failsInRow >= 5) throw StopException("5 ошибок подряд — остановлено. Возможно, исчерпан дневной лимит откликов hh.ru или изменилась страница. Отправлено: $sent. Подробности — в «Журнале».")
            } else failsInRow = 0
            if (pre == null) requests++
            if (pre == null && i < items.lastIndex && requests >= breakAt && (gentle || s.breakEveryMin > 0)) {
                val loM = s.breakMinMinutes.coerceAtLeast(1)
                val hiM = s.breakMaxMinutes.coerceAtLeast(loM)
                var left = Random.nextInt(loM * 60, hiM * 60 + 1)
                FileLog.w("APPLY", "перерыв ${left / 60} мин ${left % 60} с после $requests откликов")
                while (left > 0) {
                    progress("Перерыв ${left / 60}:${"%02d".format(left % 60)} · отправлено $sent · пропущено $skipped · осталось ${items.size - i - 1}")
                    delay(1000); left--
                }
                requests = 0
                breakAt = nextBreakAt()
            } else if (pre == null && i < items.lastIndex) {
                val lo = s.pauseMinSec.coerceAtLeast(2) * pauseK
                val hi = s.pauseMaxSec.coerceAtLeast(s.pauseMinSec.coerceAtLeast(2)) * pauseK
                var left = Random.nextInt(lo, hi + 1)
                while (left > 0) { progress("Пауза $left с · отправлено $sent · пропущено $skipped · осталось ${items.size - i - 1}"); delay(1000); left-- }
            }
        }
        } finally {
            controller.abort() // при «Остановить» прерываем сценарий на странице
        }
        repo.log("Отклики (блок ${items.size}): отправлено $sent, пропущено $skipped; осталось отмеченных $leftAfter")
        "Блок готов: отправлено $sent, пропущено $skipped." +
            if (leftAfter > 0) " Осталось отмеченных: $leftAfter — нажмите «Откликнуться» для следующих ${minOf(leftAfter, s.batchSize)}." else " Все отмеченные обработаны."
    }

    @Suppress("unused")
    private fun statusText(s: ApplyStatus) = s.ru()
}
