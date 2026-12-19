> Реализация по этому промпту лежит в репозитории: `android-app/` (сборка — `.github/workflows/android.yml`).

````markdown
# Задача: модуль «Умные отклики hh.ru + аналитика вакансий» в моём Android-приложении (через встроенный браузер)

Сначала изучи проект: язык (Kotlin), UI (Compose/XML), DI, Room, сеть, WorkManager. Встраивай модуль в существующие паттерны. Перед кодом коротко опиши план, схему БД и список файлов. Работай итерациями: 0) сборка в GitHub Actions → 1) вход и резюме в WebView → 2) сбор и оценка вакансий → 3) отклики → 4) аналитика. После каждой итерации проект должен собираться локально и в GitHub Actions.

## Подход и рамки

- Официальный API hh.ru НЕ используем. Работаем через `WebView` с обычным входом пользователя на hh.ru: логин и пароль/СМС вводит сам пользователь, cookies хранит `CookieManager`. Приложение никогда не видит и не хранит пароль.
- Данные читаем со страниц, которые пользователь и так открыл бы: страницы выдачи `https://hh.ru/search/vacancy?...` и вакансий `https://hh.ru/vacancy/<id>`. На них есть встроенный JSON состояния (см. ниже). Внутренние XHR-эндпоинты hh.ru напрямую не вызываем, действия выполняем через интерфейс страницы.
- Правила hh.ru запрещают автоматизацию, поэтому риск ограничения аккаунта на пользователе. Отсюда обязательные меры:
  - два режима: «один тап» (по умолчанию) и «авто»;
  - жёсткие лимиты;
  - при капче, проверке «я не робот», ошибке или любой неожиданной странице — немедленная остановка и показ WebView пользователю;
  - НИКАКОГО автоматического решения капчи, подмены отпечатков браузера, ротации прокси или иных способов скрыть автоматизацию.
- Письма пишутся только по фактам из резюме, без выдуманного опыта.
- **Вакансии с тестовым заданием, анкетой или опросом работодателя пропускаем полностью**: не откликаемся ни в «авто», ни в «один тап», в ручную очередь не кладём. Статус `SKIPPED_TEST`, видно в журнале и аналитике (см. «Правило: тест → пропуск»).

## Итерация 0. Сборка в GitHub Actions

Добавь в репозиторий приложения `.github/workflows/android.yml` (готовый файл ниже, подстрой под проект: версия JDK из `build.gradle(.kts)`, имя модуля `app`, есть ли `gradlew`):
- на каждый push и pull request: `./gradlew testDebugUnitTest assembleDebug`, APK и отчёты тестов выкладываются как artifact сборки;
- на тег `v*` (и вручную через «Run workflow»): подписанный `assembleRelease` и GitHub Release с APK;
- подпись только из GitHub Secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. В `app/build.gradle(.kts)` — `signingConfigs.release`, который читает их из переменных окружения, а если их нет (локальная сборка, форки) — релиз собирается без подписи и не падает;
- ключи ИИ (Gemini и др.) в сборку НЕ зашиваются и в Secrets не кладутся: пользователь вводит их в настройках приложения;
- `versionCode` = `GITHUB_RUN_NUMBER` (если задан), `versionName` — из тега;
- кеш Gradle через `gradle/actions/setup-gradle`; `gradlew` должен быть исполняемым (`git update-index --chmod=+x gradlew`).

```yaml
name: Android build

on:
  push:
    branches: ["**"]
    tags: ["v*"]
  pull_request:
  workflow_dispatch:

permissions:
  contents: write   # для создания Release по тегу

jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 40
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"

      - uses: gradle/actions/setup-gradle@v4

      - name: Unit tests + debug APK
        run: ./gradlew --no-daemon testDebugUnitTest assembleDebug

      - name: Upload debug APK
        uses: actions/upload-artifact@v4
        with:
          name: app-debug
          path: app/build/outputs/apk/debug/*.apk

      - name: Upload test reports
        if: always()
        uses: actions/upload-artifact@v4
        with:
          name: test-reports
          path: app/build/reports/tests/

      - name: Decode keystore
        if: startsWith(github.ref, 'refs/tags/v') || github.event_name == 'workflow_dispatch'
        env:
          KEYSTORE_B64: ${{ secrets.ANDROID_KEYSTORE_BASE64 }}
        run: |
          if [ -n "$KEYSTORE_B64" ]; then
            echo "$KEYSTORE_B64" | base64 -d > "$RUNNER_TEMP/release.jks"
            echo "ANDROID_KEYSTORE_PATH=$RUNNER_TEMP/release.jks" >> "$GITHUB_ENV"
          else
            echo "::warning::ANDROID_KEYSTORE_BASE64 не задан — release будет без подписи"
          fi

      - name: Release APK
        if: startsWith(github.ref, 'refs/tags/v') || github.event_name == 'workflow_dispatch'
        env:
          ANDROID_KEYSTORE_PASSWORD: ${{ secrets.ANDROID_KEYSTORE_PASSWORD }}
          ANDROID_KEY_ALIAS: ${{ secrets.ANDROID_KEY_ALIAS }}
          ANDROID_KEY_PASSWORD: ${{ secrets.ANDROID_KEY_PASSWORD }}
        run: ./gradlew --no-daemon assembleRelease

      - name: Upload release APK
        if: startsWith(github.ref, 'refs/tags/v') || github.event_name == 'workflow_dispatch'
        uses: actions/upload-artifact@v4
        with:
          name: app-release
          path: app/build/outputs/apk/release/*.apk

      - name: GitHub Release
        if: startsWith(github.ref, 'refs/tags/v')
        uses: softprops/action-gh-release@v2
        with:
          files: app/build/outputs/apk/release/*.apk
          generate_release_notes: true
```

Фрагмент подписи для `app/build.gradle.kts`:
```kotlin
android {
    signingConfigs {
        create("release") {
            val ks = System.getenv("ANDROID_KEYSTORE_PATH")
            if (ks != null) {
                storeFile = file(ks)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    defaultConfig {
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
    }
    buildTypes {
        release {
            if (System.getenv("ANDROID_KEYSTORE_PATH") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}
```
Как получить base64 ключа: `base64 -w0 release.jks` (Linux) или `[Convert]::ToBase64String([IO.File]::ReadAllBytes("release.jks"))` (PowerShell); положить в Settings → Secrets and variables → Actions. Release-ключ хранить вне репозитория, без него обновления поверх установленного APK невозможны.

## Итерация 1. Вход и резюме

- Экран «Аккаунт hh.ru»: видимый WebView на `https://hh.ru/account/login`. Пользователь входит сам. Вход определяется по наличию сессии (например, по успешной загрузке `https://hh.ru/applicant/resumes` без редиректа на логин). Кнопка «Выйти»: `CookieManager.removeAllCookies` + очистка данных модуля.
- Настройки WebView: JavaScript включён, DOM storage включён, обычный системный User-Agent WebView (НЕ подменять), отладка `WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)`. Селекторы проверяй через `chrome://inspect`.
- Резюме: открыть `https://hh.ru/applicant/resumes`, прочитать список (id, название, дата обновления) из `#HH-Lux-InitialState` или DOM (структуру изучи в DevTools), затем страницу каждого резюме → текст опыта, навыки, желаемая должность, зарплата. Сохрани в Room. Отдельное поле «Факты о себе» — дополнения, которые пользователь разрешает использовать в письмах.

## Итерация 2. Сбор и оценка вакансий

**Как читать данные.** После `onPageFinished` выполнить
`evaluateJavascript("(function(){var t=document.querySelector('#HH-Lux-InitialState');return t?t.innerHTML:null})()")`.
Результат — JSON-строка в JSON-кавычках, распаковать дважды. Проверено на реальных страницах (декабрь 2026), но структура может измениться: разбирай с `ignoreUnknownKeys` и логируй, если ключ пропал.

- **Выдача** — `vacancySearchResult.vacancies[]`:
  - `vacancyId`, `name`, `company.visibleName`, `company.@id`, `company.accreditedITEmployer`;
  - `compensation {from,to,currencyCode,gross,mode}`, `area.name`;
  - `workExperience` (`noExperience|between1And3|between3And6|moreThan6`), `publicationTime.$`;
  - `workFormats[0].workFormatsElement` (`REMOTE|HYBRID|ON_SITE`);
  - `totalResponsesCount` — сколько откликов уже есть (конкуренция!);
  - `userTestPresent` — есть тест, `@responseLetterRequired` — письмо обязательно.
  - Пагинация: `&page=N` (0…39), 50 на страницу. Всего `vacancySearchResult.totalResults`.
- **Вакансия** — `vacancyView.vacancyFull.vacancy`: `description` (HTML, экранирован), `keySkills`, `workExperience`, `compensation`, `workFormats`, `acceptLaborContract`, `civilLawContracts`. В `vacancyView.vacancyFull.extraVacancyFields.totalResponsesCount` — отклики. Текст описания можно взять и из DOM `[data-qa="vacancy-description"]`.
- Похожие вакансии одного работодателя в разных городах hh.ru схлопывает. Если собрано заметно меньше `totalResults`, дроби запрос по `experience` и `area`.

**Поисковый профиль** (привязан к резюме):
- текст;
- регион (`area=113` — Россия);
- `work_format=REMOTE|HYBRID|ON_SITE`, `experience`;
- минимальная зарплата, «только с зарплатой»;
- исключающие слова, чёрный список работодателей;
- максимум откликов конкурентов (например, не откликаться, если `totalResponsesCount > 1500`);
- максимальный возраст вакансии (по умолчанию 7 дней);
- порог оценки (по умолчанию 70);
- режим «один тап» или «авто».

**Сбор:** фоновый WebView (без показа) грузит страницы выдачи по профилям с паузой 2–4 с между страницами, не чаще раза в 2 ч на профиль. Дедупликация по `vacancyId` с таблицами `seen` и `applied`.

**Жёсткие фильтры (до ИИ):** уже откликался, тест (`userTestPresent == true` → `SKIPPED_TEST`, ИИ не вызываем, в очередь не кладём), чёрный список, исключающие слова, зарплата ниже минимума, слишком старая вакансия, слишком много откликов.

**Оценка ИИ** (интерфейс `LlmClient`, см. ниже):
- на вход — сжатое резюме и вакансия (название, описание до ~6 тыс. символов, навыки, опыт, зарплата, формат, число откликов);
- на выход — строго JSON: `{"score":0-100,"verdict":"apply|maybe|skip","matched_skills":[],"missing_skills":[],"red_flags":[],"reason":""}`;
- при нескольких резюме выбирай резюме с максимальной оценкой;
- кеш по `(vacancyId, resumeId, resumeVersion)`;
- итоговый приоритет = оценка с поправкой на свежесть и конкуренцию (меньше откликов и свежее — выше).

## Итерация 3. Отклики

**Письмо:** 600–900 знаков, по-русски; 2–3 конкретных совпадения опыта с требованиями (только из резюме и «Фактов о себе»); упоминание компании и вакансии; без шаблонных фраз и смайлов. Шаблон промпта редактируется. Если письмо необязательно, по настройке письмо можно не писать.

**Режим «один тап» (по умолчанию, безопасный):**
- экран-очередь карточек: оценка, причины, число откликов, черновик письма с правкой;
- кнопка «Откликнуться» открывает видимый WebView на странице вакансии, сама жмёт «Откликнуться», выбирает нужное резюме и вставляет письмо (те же шаги, что в авто), но кнопку «Отправить» нажимает пользователь;
- если после нажатия «Откликнуться» обнаружен тест или анкета — окно закрывается, вакансия получает `SKIPPED_TEST`, показывается следующая карточка (пользователь видит тост «Пропущено: тестовое задание»);
- после успеха — следующая карточка.

**Режим «авто» (на риск пользователя):**
- включается явным переключателем с предупреждением о правилах hh.ru;
- работает только как foreground-сеанс: открыт экран «Сеанс откликов» с видимым WebView, экран не гаснет (`FLAG_KEEP_SCREEN_ON`), сверху прогресс и большая кнопка «Стоп»;
- никакой отправки в фоне с выключенным экраном;
- шаги на странице вакансии — по таблице селекторов ниже (раздел «Селекторы hh.ru»), каждый шаг ждёт свой элемент до 10 с:
  1. кнопка отклика;
  2. если сразу открылось предупреждение «вакансия в другой стране» — по настройке «Откликаться на вакансии в других странах»: подтвердить или пропустить (`SKIPPED_RELOCATION`);
  3. **проверка на тест** (см. «Правило: тест → пропуск») — если тест, анкета или опрос, закрыть окно, ничего не отправлять, `SKIPPED_TEST`, перейти к следующей вакансии. Сеанс при этом НЕ останавливается и в счётчик неудач не идёт;
  4. если открылось окно выбора резюме — выбрать нужное резюме;
  5. если есть поле письма или кнопка «Добавить сопроводительное» — нажать, вставить текст через установку значения и события `input`/`change` (для React: нативный setter `HTMLTextAreaElement.prototype.value` + `dispatchEvent(new Event('input',{bubbles:true}))`);
  6. кнопка отправки в окне;
  7. проверка успеха: элемент успеха или текст «Вы откликнулись» / «Отклик отправлен» / «Резюме доставлено». Без подтверждения отправка не засчитывается. «Вы уже откликались» → `ALREADY_APPLIED`.
- если открылся редирект на внешний сайт работодателя, «Подтвердите, что вы не робот» (капча) или любой неизвестный экран — стоп, уведомление, показ WebView пользователю. Никаких повторов вслепую;
- темп: пауза 60–180 с между откликами;
- дневной лимит по умолчанию 20, максимум в настройках 60;
- тихие часы 23:00–8:00;
- после двух подряд неудачных отправок — сеанс завершается.

**Журнал:** вакансия, резюме, оценка, письмо, время, результат, скриншот ошибки (`WebView.capturePicture` или `PixelCopy`). Экспорт в CSV.

## Селекторы hh.ru (конфиг)

Селекторы храни в `assets/hh_selectors.json` с полем `version` и списком вариантов на каждый шаг (берётся первый видимый). Добавь возможность обновить конфиг из настроек (вставить JSON или загрузить по URL raw-файла из GitHub) без пересборки. Ищи элементы и внутри `[role="dialog"]`, и в документе, и в `iframe[src*="response"]` (у части аккаунтов форма отклика бывает во фрейме).

Статус проверки на 19.12.2026:
- **live** — проверено мной на реальных страницах hh.ru (без входа в аккаунт);
- **N проектов** — встречается в стольких независимых открытых проектах автооткликов (KOJIEHO/hh-auto-apply — Selenium, tgeruzov/hh-apply-assistant — userscript, konard/hh-job-application-automation — Playwright, plotoh/job_helper — Playwright);
- окно отклика видно только после входа, поэтому его селекторы не проверены live — проверь их в `chrome://inspect` на своём аккаунте до включения «авто».

| Шаг | Селекторы (по приоритету) | Статус |
|---|---|---|
| Кнопка отклика на странице вакансии | `[data-qa="vacancy-response-link-top"]`, `[data-qa="vacancy-response-link-bottom"]` | top — live (это `<a href="/applicant/vacancy_response?vacancyId=…&employerId=…">`), 4 проекта; bottom — 3 проекта |
| Кнопка отклика в выдаче | `[data-qa="vacancy-serp__vacancy_response"]` | live (та же ссылка), 2 проекта |
| Заголовок/ссылка в выдаче | `[data-qa="serp-item__title"]`, `[data-qa="serp-item__title-text"]` | live |
| Окно отклика | `[data-qa="vacancy-response-popup-form"]`, `form[name="vacancy_response"]`, `[role="dialog"]`, `[data-qa="bottom-sheet-content"]` | 1–2 проекта |
| Выбор резюме | `[data-qa="resume-selector"]`, `input[type="radio"][name="resume"]`, `input[type="radio"][value="<resumeId>"]`; запасной вариант — карточка резюме по тексту названия | 1 проект — обязательно проверить |
| Кнопка «Добавить сопроводительное» | `[data-qa="add-cover-letter"]`, `[data-qa="vacancy-response-letter-toggle"]` | 2 проекта каждый |
| Поле письма | `textarea[data-qa="vacancy-response-popup-form-letter-input"]`, `textarea[data-qa="vacancy-response-form-letter-input"]` | первый — 4 проекта |
| Отправка | `[data-qa="vacancy-response-submit-popup"]` | 3 проекта |
| Письмо после отклика (если hh.ru предлагает приложить письмо уже после отправки) | кнопка `[data-qa="responded-success-attach-cover-letter"]` → то же поле письма → `[data-qa="vacancy-response-letter-submit"]` | 2–3 проекта |
| Предупреждение «другая страна» | контейнер `[data-qa="relocation-warning-title"]`; подтвердить `[data-qa="relocation-warning-confirm"]` или кнопка с текстом «Всё равно откликнуться»; отменить `[data-qa="relocation-warning-abort"]` | 2 проекта |
| Успех | `[data-qa="vacancy-response-success-standard-notification"]`, `[data-qa="vacancy-response-success"]`; текст `/вы откликнулись\|отклик отправлен\|резюме доставлено/i` | текст — 3 проекта, элементы — 1 |
| Уже откликался | `[data-qa="already-responded-text"]`, `[data-qa="vacancy-response-link-view-topic"]`, текст «Вы уже откликались»; в выдаче `[data-qa="vacancy-serp__vacancy_responded"]` | 1–2 проекта |
| Ошибка в окне | атрибут `[data-qa-popup-error-code]` (значения `test-required`, `alreadyapplied` и др.), `[data-qa="vacancy-response-error-notification"]` | 1 проект |
| Капча | `img[data-qa="account-captcha-picture"]`, `iframe[src*="captcha" i]`, `[data-qa*="captcha" i]`, URL с `/captcha`, текст «вы не робот» | по 1 проекту |
| Описание, навыки, опыт (страница вакансии) | `[data-qa="vacancy-title"]`, `[data-qa="vacancy-salary"]`, `[data-qa="vacancy-experience"]`, `[data-qa="vacancy-description"]`, `[data-qa="skills-element"]` | live |

hh.ru периодически меняет разметку (например, в октябре 2026 карточка выдачи сменилась с `div` на `article`). Поэтому: не завязывайся на классы CSS, только на `data-qa`, `role`, `name` и текст; при ненайденном шаге — стоп с сообщением «селектор <шаг> не найден, версия конфига N» и скриншотом, чтобы пользователь мог обновить конфиг.

## Правило: тест → пропуск

Вакансия пропускается без отклика (`SKIPPED_TEST`), если сработал любой признак, проверяемый в таком порядке:
1. **До открытия вакансии** — в выдаче `userTestPresent == true` (проверено live в `#HH-Lux-InitialState`). ИИ не вызываем.
2. **На странице вакансии** — аналогичный флаг в `vacancyView` (найди точный ключ в DevTools на вакансии с тестом, разбирай с `ignoreUnknownKeys`) или текст «работодатель просит пройти тест» / «ответьте на вопросы».
3. **После нажатия «Откликнуться»** — в окне или на странице:
   - элементы `[data-qa="employer-asking-for-test"]`, `[data-qa="task-question"]`, `[data-qa="task-body"]`, `[data-qa="test-description"]` (2 проекта для первых трёх);
   - `[data-qa-popup-error-code="test-required"]`;
   - текст `/необходимо\s+пройти\s+тест|тестовое\s+задание|ответьте\s+на\s+(следующие\s+)?вопрос|анкета\s+работодателя|пройти\s+опрос/i` внутри окна отклика;
   - переход на отдельную страницу формы отклика `https://hh.ru/applicant/vacancy_response?vacancyId=…`, на которой есть вопросы (поля `radio`/`checkbox`/`textarea` кроме поля письма), или URL с `vrsurvey`.
4. Действие: закрыть окно (`[data-qa="vacancy-response-popup-close"]`, `[data-qa="modal-close"]` или «Назад»), ничего не заполнять и не отправлять, записать в журнал причину и сработавший признак, добавить `vacancyId` в `seen`, чтобы не открывать повторно. В аналитике — отдельная строка «Пропущено из-за теста» (доля по профилю).

Неоднозначный экран (есть поля ввода, но признаки теста не сработали) — это «неизвестный экран»: стоп и показ пользователю, а не попытка заполнить.

## Итерация 4. Аналитика

**Мои отклики:** периодически (не чаще раза в 6 ч) открывать `https://hh.ru/applicant/negotiations` и читать статусы откликов (структуру изучи в DevTools): отклик, просмотрен, приглашение, отказ. Метрики:
- воронка «отправлено → просмотрено → приглашение»;
- конверсия по резюме, по профилю, по корзинам оценки, по наличию письма, по числу откликов конкурентов и возрасту вакансии на момент отклика;
- время до ответа;
- рекомендации: «вакансии с 1000+ откликов дают 0,5% приглашений — снизьте лимит конкурентов до 500».

**Рынок по профилю** (из собранных выдач):
- число вакансий, медиана откликов и откликов в день (`totalResponsesCount` / дни с публикации) — индекс конкуренции;
- зарплаты (медиана, 25–75%) по опыту;
- доля вакансий без опыта или с опытом 1–3 года;
- топ навыков и «пробелы» (частые `missing_skills` в вакансиях с высокой оценкой);
- топ работодателей и массовые наниматели (одинаковая вакансия во многих городах).

**Экраны:**
- «Дашборд»: KPI, воронка, графики за 30 дней;
- «Рынок»: конкуренция, зарплаты, навыки, пробелы;
- «Очередь»;
- «Журнал».

Графики — библиотекой проекта, иначе Vico (Compose) или MPAndroidChart.

## Модель ИИ (провайдер-независимо, Gemini — основной пресет)

- `interface LlmClient { suspend fun complete(system: String, user: String, jsonMode: Boolean, jsonSchema: String? = null): LlmResult }`, где `LlmResult(text, inputTokens, outputTokens, finishReason)`.
- Экран «Модель ИИ»: выбор провайдера из пресетов, поле ключа, модель, температура, кнопка «Проверить ключ», дневной бюджет токенов. Пресеты:
  - **Google Gemini** (по умолчанию);
  - OpenAI-совместимый (OpenAI, DeepSeek, OpenRouter, Ollama/LM Studio `http://<ip>:11434/v1` — свои `baseUrl`, `apiKey`, `model`);
  - для несовместимых API (YandexGPT, GigaChat) — отдельный адаптер того же интерфейса.

**`GeminiClient` (нативный API, ключ из Google AI Studio — aistudio.google.com → Get API key):**
- запрос: `POST https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent`, заголовок `x-goog-api-key: <ключ>` (не в URL, чтобы ключ не попадал в логи), `Content-Type: application/json`;
- тело:
  ```json
  {
    "systemInstruction": {"parts": [{"text": "<system>"}]},
    "contents": [{"role": "user", "parts": [{"text": "<user>"}]}],
    "generationConfig": {
      "temperature": 0.3,
      "maxOutputTokens": 2048,
      "responseMimeType": "application/json",
      "responseSchema": { ... }
    }
  }
  ```
  `responseMimeType`/`responseSchema` — только при `jsonMode`; для оценки вакансии передай схему (`score` integer, `verdict` enum `apply|maybe|skip`, массивы строк, `reason` string), для письма — обычный текст;
- ответ: текст = склейка `candidates[0].content.parts[*].text` (части с `"thought": true`, если есть, пропускать); токены — `usageMetadata.promptTokenCount` / `candidatesTokenCount`; `candidates[0].finishReason` (`STOP`, `MAX_TOKENS`, `SAFETY`, …) и `promptFeedback.blockReason` — если ответа нет или заблокирован, это ошибка `BLOCKED` с понятным текстом, а не пустая оценка;
- список моделей: `GET https://generativelanguage.googleapis.com/v1beta/models?pageSize=100` с тем же заголовком; показывать только те, у которых в `supportedGenerationMethods` есть `generateContent`. Это же — кнопка «Проверить ключ». Имя модели не хардкодь: по умолчанию выбери самую новую модель семейства `flash` из списка (дёшево и быстро), пользователь может выбрать `pro`;
- ошибки: `400 INVALID_ARGUMENT` с `API_KEY_INVALID` → «Неверный ключ»; `403 PERMISSION_DENIED` → «Ключ не имеет доступа к Gemini API»; `400 FAILED_PRECONDITION` «User location is not supported» → понятное сообщение, что Gemini API недоступен в регионе пользователя, и подсказка выбрать модели Gemini через другой пресет (например, OpenRouter); `429 RESOURCE_EXHAUSTED` → ждать `retryDelay` из `error.details` (`google.rpc.RetryInfo`), иначе экспоненциальный backoff; `500/503` → повтор. На бесплатном тарифе лимиты в минуту малы — очередь оценок с ограничением частоты (настройка «запросов в минуту», по умолчанию 10);
- альтернатива без отдельного адаптера: OpenAI-совместимый эндпоинт Gemini `https://generativelanguage.googleapis.com/v1beta/openai/` (`Authorization: Bearer <ключ>`, `/chat/completions`, `response_format: {"type":"json_object"}`). Его можно оставить как запасной режим, но основной — нативный (схема ответа, причины блокировки, точные токены).

**Общее для всех провайдеров:**
- ключи — в `EncryptedSharedPreferences` / Keystore, в логах маскировать (`AIza…XXXX`), в бэкап не включать (`android:allowBackup` правила / `dataExtractionRules`);
- таймауты (connect 15 с, read 60 с), 3 повтора с backoff, учёт токенов и дневной бюджет;
- невалидный JSON — одна повторная попытка с напоминанием «ответь только JSON по схеме», затем `skip` с ошибкой;
- unit-тесты `GeminiClient` на MockWebServer: успешный ответ, JSON-режим, `SAFETY`-блок, 429 с `retryDelay`, неверный ключ, неподдерживаемый регион.

## Данные (Room)

Таблицы:
- `resume`
- `search_profile`
- `vacancy` (json, responses, publishedAt, fetchedAt)
- `evaluation`
- `application` (vacancyId, resumeId, message, mode, sentAt, result: `SENT|ALREADY_APPLIED|SKIPPED_TEST|SKIPPED_RELOCATION|FAILED|STOPPED`, skipReason, error, screenshotPath)
- `negotiation_status`
- `blacklist_employer`
- `selector_config` (версия и JSON селекторов)
- `llm_settings` (провайдер, модель, параметры; сам ключ — не в Room, а в зашифрованном хранилище)
- `app_log`

Индексы и миграции.

## Проверка

- Unit-тесты:
  - разбор `#HH-Lux-InitialState` на сохранённых HTML-фикстурах выдачи и вакансии;
  - фильтры, приоритет, лимиты, тихие часы;
  - парсер JSON оценки (в том числе битый JSON);
  - выбор резюме.
- Instrumented-тест WebView на локальных HTML-фикстурах с той же разметкой (`data-qa`) кнопок и окна отклика:
  - обычный отклик с письмом — шаги проходят, успех засчитан;
  - окно с `[data-qa="employer-asking-for-test"]` / `task-question` / `test-required` — `SKIPPED_TEST`, ничего не отправлено, сеанс продолжается;
  - предупреждение «другая страна» — подтверждение или пропуск по настройке;
  - капча и неизвестный экран — остановка.
- Все unit-тесты запускаются в GitHub Actions; сборка зелёная, APK скачивается из artifacts.
- Ручной прогон на реальном аккаунте: сначала в `chrome://inspect` сверить таблицу селекторов на окне отклика (обычная вакансия и вакансия с тестом) и обновить `hh_selectors.json`; затем режим «один тап», 3 вакансии, среди них одна с тестом — она должна быть пропущена. Затем «авто» с лимитом 2 при открытом экране. Отклики должны появиться в «Откликах» на hh.ru, кнопка «Стоп» должна срабатывать мгновенно.
- В конце перечисли, что сделано, что проверено, какие селекторы и структуры подтверждены в DevTools, а какие предположены.
````
